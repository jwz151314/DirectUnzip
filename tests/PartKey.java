package cn.directunzip.mobile;

import javax.crypto.SecretKey;
import javax.crypto.KeyGenerator;

// A process-local key lets the JVM test the record codec without an Android device.
final class PartKey {
    private static SecretKey key;
    static SecretKey open() throws java.io.IOException {
        try {
            if (key == null) key = KeyGenerator.getInstance("AES").generateKey();
            return key;
        } catch (java.security.GeneralSecurityException error) { throw new java.io.IOException(error); }
    }
}
