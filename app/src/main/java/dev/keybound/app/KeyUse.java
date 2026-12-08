package dev.keybound.app;

/** The settings are fixed when a key is created, not when its certificate is installed. */
final class KeyUse {
    static final int PIN=1, BIOMETRIC=2, EITHER=3;
    static final String P256_WARNING="P-256 is broken.";
    static final KeyUse DEFAULT=new KeyUse(false,0,EITHER);
    final boolean unlocked;
    final int seconds, method;
    KeyUse(boolean unlocked,int seconds,int method){
        if(seconds<0||seconds>86400||method<PIN||method>EITHER)
            throw new IllegalArgumentException("Use an authentication window between 1 second and 24 hours.");
        this.unlocked=unlocked;this.seconds=seconds;this.method=method;
    }
    static String methodLabel(int method){
        return method==PIN?"PIN, pattern, or password":method==BIOMETRIC?"Strong biometric":"PIN, pattern, password, or strong biometric";
    }
}
