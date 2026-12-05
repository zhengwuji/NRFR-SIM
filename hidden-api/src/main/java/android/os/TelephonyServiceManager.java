package android.os;

public class TelephonyServiceManager {
    public static final class ServiceRegisterer {
        public IBinder get() {
            throw new RuntimeException("Stub!");
        }
    }

    public ServiceRegisterer getCarrierConfigServiceRegisterer() {
        throw new RuntimeException("Stub!");
    }
}
