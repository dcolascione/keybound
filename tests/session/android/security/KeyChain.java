package android.security;
public final class KeyChain {
 public static boolean managed=true;
 public static AppUriAuthenticationPolicy policy=new AppUriAuthenticationPolicy.Builder().build();
 public static boolean isCredentialManagementApp(android.content.Context c){return managed;}
 public static AppUriAuthenticationPolicy getCredentialManagementAppPolicy(android.content.Context c){return policy;}
}
