package aqua.blatt7.security;

import java.io.IOException;
import java.io.Serializable;
import java.net.InetSocketAddress;
import java.security.InvalidKeyException;
import java.security.Key;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.NoSuchAlgorithmException;
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;

import javax.crypto.BadPaddingException;
import javax.crypto.Cipher;
import javax.crypto.IllegalBlockSizeException;
import javax.crypto.KeyGenerator;
import javax.crypto.NoSuchPaddingException;
import javax.crypto.SealedObject;
import javax.crypto.SecretKey;

import aqua.blatt1.common.msgtypes.KeyExchangeMessage;
import messaging.Endpoint;
import messaging.Message;

public class SecureEndpoint extends Endpoint {

    private final Endpoint ENDPOINT;

    private KeyPair keyPair;
    private final Map<InetSocketAddress, CipherPair> SESSIONS = new ConcurrentHashMap<>();
    private final Queue<Message> msgQueue = new ConcurrentLinkedQueue<>();

    private static final int MAX_ATTEMPTS = 3;
    private static final long TIMEOUT_MS = 1000;

    public SecureEndpoint(int port) {
        super();
        ENDPOINT = new Endpoint(port);
        try {
            initializeKeyPair();
        } catch (NoSuchAlgorithmException | NoSuchPaddingException | InvalidKeyException e) {
            throw new RuntimeException(e);
        }
    }

    public SecureEndpoint() {
        super();
        ENDPOINT = new Endpoint();
        try {
            initializeKeyPair();
        } catch (NoSuchAlgorithmException | NoSuchPaddingException | InvalidKeyException e) {
            throw new RuntimeException(e);
        }
    }

    private void initializeKeyPair() throws NoSuchAlgorithmException, NoSuchPaddingException, InvalidKeyException {
        KeyPairGenerator keyPairGenerator = KeyPairGenerator.getInstance("RSA");
        keyPairGenerator.initialize(2048);
        keyPair = keyPairGenerator.generateKeyPair();
    }

    @Override
    public void send(InetSocketAddress target, Serializable payload) throws RuntimeException {
        if (!SESSIONS.containsKey(target)) {
            exchangeKeys(target);
        }
        CipherPair sessionPair = SESSIONS.get(target);
        ENDPOINT.send(target, encryptPayload(payload, sessionPair.getEncryptCipher()));
    }

    private CipherPair exchangeKeys(InetSocketAddress target) {
        KeyExchangeMessage msg = new KeyExchangeMessage(keyPair.getPublic(), null);

        for (int attempt = 0; attempt < MAX_ATTEMPTS; attempt++) {
            ENDPOINT.send(target, msg);
            long deadline = System.currentTimeMillis() + TIMEOUT_MS;
            while (!SESSIONS.containsKey(target)) {
                long remaining = deadline - System.currentTimeMillis();
                if (remaining <= 0) {
                    break;
                }
                Message receivedMessage = ENDPOINT.nonBlockingReceive();
                if (receivedMessage != null) {
                    if (receivedMessage.getPayload() instanceof KeyExchangeMessage exchangeMessage) {
                        processKeyExchangeMessage(receivedMessage.getSender(), exchangeMessage);
                    } else {
                        msgQueue.add(receivedMessage);
                    }
                }
                else {
                    try {
                        Thread.sleep(10);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        throw new RuntimeException(e);
                    }
                }
            }

            CipherPair session = SESSIONS.get(target);
            if (session != null) {
                return session;
            }
        }

        throw new RuntimeException("Key exchange with " + target + " failed");
    }

    private void receivePublicKeyMessage(InetSocketAddress sender, Key receivedKey) throws RuntimeException {
        try {
            KeyGenerator sessionKeyGenerator = KeyGenerator.getInstance("AES");
            sessionKeyGenerator.init(128);
            SecretKey sessionKey = sessionKeyGenerator.generateKey();

            CipherPair pair = createPairFromSessionKey(sessionKey);
            SESSIONS.put(sender, pair);

            Cipher wrapCipher = Cipher.getInstance("RSA");
            wrapCipher.init(Cipher.WRAP_MODE, receivedKey);

            KeyExchangeMessage wrapExchangeMessage = new KeyExchangeMessage(null, wrapCipher.wrap(sessionKey));
            ENDPOINT.send(sender, wrapExchangeMessage);

        } catch (NoSuchAlgorithmException | InvalidKeyException | NoSuchPaddingException | IllegalBlockSizeException e) {
            throw new RuntimeException(e);
        }
    }

    
    private void receiveWrappedSessionKeyMessage(InetSocketAddress sender, byte[] wrappedKey) {
        try {
            Cipher unwrapCipher = Cipher.getInstance("RSA");
            unwrapCipher.init(Cipher.UNWRAP_MODE, keyPair.getPrivate());
            Key sessionKey = unwrapCipher.unwrap(wrappedKey, "AES", Cipher.SECRET_KEY);
            
            CipherPair pair = createPairFromSessionKey(sessionKey);
            
            SESSIONS.put(sender, pair);
            // synchronized(SESSIONS) {
            //     SESSIONS.notifyAll();
            // }
            
        } catch (NoSuchAlgorithmException | InvalidKeyException | NoSuchPaddingException e) {
            throw new RuntimeException(e);
        }
    }

    private CipherPair createPairFromSessionKey(Key sessionKey) throws NoSuchAlgorithmException, NoSuchPaddingException, InvalidKeyException {
        Cipher decryptSessionCipher = Cipher.getInstance("AES");
        decryptSessionCipher.init(Cipher.DECRYPT_MODE, sessionKey);
        Cipher encryptSessionCipher = Cipher.getInstance("AES");
        encryptSessionCipher.init(Cipher.ENCRYPT_MODE, sessionKey);
        
        return new CipherPair(encryptSessionCipher, decryptSessionCipher);
    }
    
    private Serializable encryptPayload(Serializable payload, Cipher encryptCipher) throws RuntimeException {
        SealedObject sealedObject;
        try {
            synchronized(encryptCipher) {
                sealedObject = new SealedObject(payload, encryptCipher);
            }
            return sealedObject;
        } catch (IOException | IllegalBlockSizeException e) {
            throw new RuntimeException(e);
        }
    }

    @Override
    public Message blockingReceive() {
        Message receivedMessage = msgQueue.poll();
        if (receivedMessage == null) {
            receivedMessage = ENDPOINT.blockingReceive();
        }
        
        if (receivedMessage.getPayload() instanceof KeyExchangeMessage exchangeMessage) {
            processKeyExchangeMessage(receivedMessage.getSender(), exchangeMessage);
            return blockingReceive();
        }

        SealedObject sealedObject = (SealedObject) receivedMessage.getPayload();
        return new Message(decryptMessage(receivedMessage.getSender(), sealedObject), receivedMessage.getSender());
    }

    @Override
    public Message nonBlockingReceive() {
        Message receivedMessage = msgQueue.poll();
        if (receivedMessage == null) {
            receivedMessage = ENDPOINT.blockingReceive();
        }
        
        if (receivedMessage.getPayload() instanceof KeyExchangeMessage exchangeMessage) {
            processKeyExchangeMessage(receivedMessage.getSender(), exchangeMessage);
            return nonBlockingReceive();
        }
        
        SealedObject sealedObject = (SealedObject) receivedMessage.getPayload();
        return new Message(decryptMessage(receivedMessage.getSender(), sealedObject), receivedMessage.getSender());
    }

    private void processKeyExchangeMessage(InetSocketAddress sender, KeyExchangeMessage exchangeMessage) {
        if (exchangeMessage.getWrappedKey() != null) {
            receiveWrappedSessionKeyMessage(sender, exchangeMessage.getWrappedKey());
        } else if (exchangeMessage.getKey() != null) {
            receivePublicKeyMessage(sender, exchangeMessage.getKey());
        }
    }

    private Serializable decryptMessage(InetSocketAddress sender, SealedObject encryptedPayload) {
        Serializable unsealedObject;
        try {
            Cipher sessionDecryptCipher = SESSIONS.get(sender).getDecryptCipher();
            if (sessionDecryptCipher == null) {
                throw new RuntimeException("Cipher pair for Address " + sender + " is not yet set.");
            }
            synchronized(sessionDecryptCipher) {
                unsealedObject = (Serializable) encryptedPayload.getObject(sessionDecryptCipher);
            }
        } catch (IOException | ClassNotFoundException | IllegalBlockSizeException | BadPaddingException e) {
            throw new RuntimeException(e);
        }

        return unsealedObject;
    }
}
