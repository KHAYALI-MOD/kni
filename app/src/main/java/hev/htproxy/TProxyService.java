package hev.htproxy;

/**
 * JNI binding shipped inside hev-socks5-tunnel.
 *
 * src/hev-jni.c registers native methods against this exact class name.
 * Keep the package and class name synchronized with PKGNAME/CLSNAME.
 */
public final class TProxyService {
    private TProxyService() {
    }

    static {
        System.loadLibrary("hev-socks5-tunnel");
    }

    public static native boolean TProxyStartService(String config_path, int fd);

    public static native boolean TProxyStopService();

    public static native boolean TProxyIsRunning();

    public static native long[] TProxyGetStats();

    /** Configure bounded raw TUN packet capture before starting the HEV engine. */
    public static native boolean TProxyConfigurePcap(String path, long maxBytes);
}
