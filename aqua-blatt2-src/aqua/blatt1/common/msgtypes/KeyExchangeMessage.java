package aqua.blatt1.common.msgtypes;

import java.io.Serializable;
import java.security.Key;

@SuppressWarnings("serial")
public class KeyExchangeMessage implements Serializable {
    private final Key key;
    private final byte[] wrappedKey;

    public KeyExchangeMessage(Key key, byte[] wrappedKey) {
        this.key = key;
        this.wrappedKey = wrappedKey;
    }

    public Key getKey() {
        return key;
    }

    public byte[] getWrappedKey() {
        return wrappedKey;
    }
}
