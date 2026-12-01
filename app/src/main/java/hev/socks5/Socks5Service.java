package hev.socks5;

public final class Socks5Service {
    private Socks5Service() { }

    static {
        System.loadLibrary("hev-socks5-server");
    }

    public static native boolean Socks5StartService(String configPath);
    public static native boolean Socks5StopService();
    public static native boolean Socks5IsRunning();
}
