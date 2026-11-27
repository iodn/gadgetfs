package android.util;

// Host-only script tests use the JVM implementation of Android's Base64 API.
public final class Base64 {
    public static final int NO_WRAP = 2;
    public static String encodeToString(byte[] bytes, int flags) {
        return java.util.Base64.getEncoder().encodeToString(bytes);
    }
}
