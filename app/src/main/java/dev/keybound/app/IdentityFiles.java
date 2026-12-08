package dev.keybound.app;

import java.io.File;

/** Stable per-key storage, including the original single-identity app layout. */
final class IdentityFiles {
    static final String LEGACY_ALIAS="keybound-personal-v1";
    static void validateAlias(String alias){
        if(!LEGACY_ALIAS.equals(alias) && (alias==null || !alias.matches("keybound-[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")))
            throw new IllegalArgumentException("Unknown identity alias.");
    }
    static File directory(File root,String alias){
        validateAlias(alias);
        return LEGACY_ALIAS.equals(alias)?root:new File(new File(root,"identities"),alias);
    }
    static String preferences(String alias){validateAlias(alias);return LEGACY_ALIAS.equals(alias)?"identity":"identity-"+alias;}
}
