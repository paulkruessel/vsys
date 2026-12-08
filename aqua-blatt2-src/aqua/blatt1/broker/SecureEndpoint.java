package aqua.blatt1.broker;

import messaging.Endpoint;
import messaging.Message;

import javax.crypto.Cipher;
import javax.crypto.spec.SecretKeySpec;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.io.Serializable;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;

public class SecureEndpoint extends Endpoint {

    private final Endpoint endpoint;

    private final SecretKeySpec secretKey = new SecretKeySpec(
            "CAFEBABECAFEBABE".getBytes(StandardCharsets.UTF_8),
            "AES"
    );

    private final Cipher encryptCipher;
    private final Cipher decryptCipher;

    public SecureEndpoint() {
        this(new Endpoint());
    }

    public SecureEndpoint(int port) {
        this(new Endpoint(port));
    }

    private SecureEndpoint(Endpoint endpoint) {
        this.endpoint = endpoint;

        try {
            encryptCipher = Cipher.getInstance("AES");
            decryptCipher = Cipher.getInstance("AES");

            encryptCipher.init(Cipher.ENCRYPT_MODE, secretKey);
            decryptCipher.init(Cipher.DECRYPT_MODE, secretKey);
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
            byte[] encryptedPayload;

            synchronized (encryptCipher) {
                encryptedPayload =
                        encryptCipher.doFinal(serializedPayload);
            }

            endpoint.send(address, encryptedPayload);
        } catch (IOException | GeneralSecurityException e) {
            throw new IllegalStateException(
                    "Nachricht konnte nicht verschlüsselt werden", e
            );
        }
    }

    @Override
    public Message blockingReceive() {
        Message message = endpoint.blockingReceive();
        return decrypt(message);
    }

    @Override
    public Message nonBlockingReceive() {
        Message message = endpoint.nonBlockingReceive();

        if (message == null) {
            return null;
        }

        return decrypt(message);
    }

    private Message decrypt(Message message) {

        byte[] encryptedPayload = (byte[]) message.getPayload();

        try {
            byte[] serializedPayload;

            synchronized (decryptCipher) {
                serializedPayload =
                        decryptCipher.doFinal(encryptedPayload);
            }

            Serializable payload = deserialize(serializedPayload);
            return new Message(payload, message.getSender());
        } catch (Exception e) {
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