package aqua.blatt1.broker;

import messaging.Endpoint;
import messaging.Message;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;

import aqua.blatt1.common.msgtypes.KeyExchangeMessage;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.io.Serializable;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import java.security.interfaces.RSAPublicKey;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;

public class SecureEndpoint extends Endpoint {

    private final Endpoint endpoint;

    private final KeyPair keyPair;

    private Map <InetSocketAddress, SecretKey> sessionKeys = new ConcurrentHashMap<>();

    private final Map<InetSocketAddress, List<byte[]>> pendingMessages = new ConcurrentHashMap<>();

    public SecureEndpoint() {
        this(new Endpoint());
    }

    public SecureEndpoint(int port) {
        this(new Endpoint(port));
    }

    private SecureEndpoint(Endpoint endpoint) {
        this.endpoint = endpoint;

        try {
            KeyPairGenerator keyPairGenerator = KeyPairGenerator.getInstance("RSA");
            keyPairGenerator.initialize(2048, new SecureRandom());
            keyPair = keyPairGenerator.generateKeyPair();

        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(
                    "SecureEndpoint konnte nicht initialisiert werden", e
            );
        }
    }

    @Override
    public void send(InetSocketAddress address, Serializable payload) {
        try {
            byte[] serializedPayload = serialize(payload);
            SecretKey key = sessionKeys.get(address);

            if (key != null) {
                sendEncrypted(address, serializedPayload, key);
                return;
            }

            List<byte[]> pending = pendingMessages.get(address);

            if (pending == null) {
                pending = new ArrayList<>();
                pending.add(serializedPayload);
                pendingMessages.put(address, pending);

                endpoint.send(address, new KeyExchangeMessage(keyPair.getPublic()));
            } else {
                pending.add(serializedPayload);
            }
        } catch (Exception e) {
            throw new IllegalStateException(
                    "Fehler beim Senden der Nachricht", e
            );
        }
    }

    private void sendEncrypted(InetSocketAddress address, byte[] serializedPayload, SecretKey key) throws GeneralSecurityException {
        Cipher cipher = Cipher.getInstance("AES");
        cipher.init(Cipher.ENCRYPT_MODE, key);
        byte[] encryptedPayload = cipher.doFinal(serializedPayload);
        endpoint.send(address, encryptedPayload);
    }

    @Override
    public Message blockingReceive() {
        while(true) {
            Message message = endpoint.blockingReceive();

            if (message.getPayload() instanceof KeyExchangeMessage) {
                handleKeyExchange(message);
                continue;
            }

            return decrypt(message);
        }
    }

    @Override
    public Message nonBlockingReceive() {
        while (true) {
            Message message = endpoint.nonBlockingReceive();

            if (message == null) {
                return null;
            }

            if (message.getPayload() instanceof KeyExchangeMessage) {
                handleKeyExchange(message);
                continue;
            }

            return decrypt(message);
        }
    }

    private synchronized void handleKeyExchange(Message message) {
        InetSocketAddress sender = message.getSender();
        KeyExchangeMessage exchange =
                (KeyExchangeMessage) message.getPayload();

        try {
            if (exchange.getPublicKey() != null) {
                 // Sitzungsschlüssel erzeugen und zurücksenden.
                SecretKey key = sessionKeys.get(sender);

                if (key == null) {
                    KeyGenerator generator =
                            KeyGenerator.getInstance("AES");
                    generator.init(256);
                    key = generator.generateKey();

                    sessionKeys.put(sender, key);
                }

                Cipher rsa = Cipher.getInstance(
                        "RSA/ECB/PKCS1Padding"
                );
                rsa.init(
                        Cipher.ENCRYPT_MODE,
                        exchange.getPublicKey()
                );

                byte[] encryptedKey = rsa.doFinal(key.getEncoded());

                endpoint.send(
                        sender,
                        new KeyExchangeMessage(encryptedKey)
                );

                sendPendingMessages(sender, key);
            } else {
                // Antwort mit dem privaten RSA-Schlüssel öffnen.
                if (!pendingMessages.containsKey(sender)
                        || sessionKeys.containsKey(sender)) {
                    return;
                }

                Cipher rsa = Cipher.getInstance(
                        "RSA/ECB/PKCS1Padding"
                );
                rsa.init(
                        Cipher.DECRYPT_MODE,
                        keyPair.getPrivate()
                );

                byte[] keyBytes =
                        rsa.doFinal(exchange.getEncryptedKey());

                SecretKey key = new SecretKeySpec(keyBytes, "AES");
                sessionKeys.put(sender, key);

                sendPendingMessages(sender, key);
            }
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(
                    "Schlüsselaustausch fehlgeschlagen", e
            );
        }
    }

    private void sendPendingMessages(
        InetSocketAddress address,
        SecretKey key) throws GeneralSecurityException {

        List<byte[]> waiting = pendingMessages.remove(address);

        if (waiting != null) {
            for (byte[] serializedPayload : waiting) {
                sendEncrypted(address, serializedPayload, key);
            }
        }
    }

    private Message decrypt(Message message) {
        SecretKey key = sessionKeys.get(message.getSender());

        if (key == null) {
            throw new IllegalStateException(
                    "Kein Sitzungsschlüssel für " + message.getSender()
            );
        }

        try {
            Cipher cipher = Cipher.getInstance("AES");
            cipher.init(Cipher.DECRYPT_MODE, key);

            byte[] serializedPayload =
                    cipher.doFinal((byte[]) message.getPayload());

            Serializable payload = deserialize(serializedPayload);

            return new Message(payload, message.getSender());
        } catch (IOException
                | ClassNotFoundException
                | GeneralSecurityException e) {

            throw new IllegalStateException(
                    "Nachricht konnte nicht entschlüsselt werden", e
            );
        }
    }

    private static byte[] serialize(Serializable payload)
            throws IOException {

        try (ByteArrayOutputStream bytes = new ByteArrayOutputStream();
             ObjectOutputStream objects = new ObjectOutputStream(bytes)) {

            objects.writeObject(payload);
            objects.flush();
            return bytes.toByteArray();
        }
    }

    private static Serializable deserialize(byte[] data)
            throws IOException, ClassNotFoundException {

        try (ObjectInputStream objects = new ObjectInputStream(
                new ByteArrayInputStream(data))) {

            return (Serializable) objects.readObject();
        }
    }
}