package dev.keybound.app;

/** New-identity form selection; does not change any stored identity. */
final class IdentityChoice {
    static final int EC_STRONGBOX=311, EC_TEE=312, ML_DSA_TEE=313, RSA_STRONGBOX=314;
    private IdentityChoice() {}
    static int initial(int saved,boolean strongBox,boolean pq) {
        if(saved==EC_TEE || (saved==ML_DSA_TEE && pq)
            || (strongBox && (saved==EC_STRONGBOX || saved==RSA_STRONGBOX))) return saved;
        return strongBox?RSA_STRONGBOX:EC_TEE;
    }
}
