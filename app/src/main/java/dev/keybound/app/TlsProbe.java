package dev.keybound.app;

import android.content.Context;
import android.security.KeyChain;
import java.net.*;
import java.security.*;
import java.security.cert.X509Certificate;
import javax.net.ssl.*;

final class TlsProbe {
    static String test(Context context,String keyAlias,String target,boolean tls13Only)throws Exception {
        URL url=new URL(target);
        if(!"https".equalsIgnoreCase(url.getProtocol()) || url.getHost().trim().isEmpty() || url.getUserInfo()!=null)throw new IllegalArgumentException("Enter an HTTPS URL without embedded credentials.");
        PrivateKey key=KeyChain.getPrivateKey(context,keyAlias);
        X509Certificate[] chain=KeyChain.getCertificateChain(context,keyAlias);
        if(key==null || chain==null || chain.length==0)throw new GeneralSecurityException("No KeyChain identity available.");
        PublicKey publicKey=chain[0].getPublicKey();
        String pq=Pki.mlDsaName(publicKey);
        boolean rsa=Pki.isRsa(publicKey),ed25519=Pki.isEd25519(publicKey);
        X509KeyManager manager=new X509KeyManager(){
            public String chooseClientAlias(String[] types,Principal[] issuers,Socket socket){if(types!=null)for(String type:types)if(matches(type))return keyAlias;return null;}
            public String[] getClientAliases(String type,Principal[] issuers){return matches(type)?new String[]{keyAlias}:null;}
            private boolean matches(String type){return pq!=null?(pq.equalsIgnoreCase(type)||"ML-DSA".equalsIgnoreCase(type)):ed25519?("Ed25519".equalsIgnoreCase(type)||"EdDSA".equalsIgnoreCase(type)):(rsa?"RSA":"EC").equalsIgnoreCase(type);}
            public X509Certificate[] getCertificateChain(String alias){return keyAlias.equals(alias)?chain:null;}
            public PrivateKey getPrivateKey(String alias){return keyAlias.equals(alias)?key:null;}
            public String[] getServerAliases(String t,Principal[] i){return null;}
            public String chooseServerAlias(String t,Principal[] i,Socket s){return null;}
        };
        SSLContext ssl=SSLContext.getInstance("TLS");ssl.init(new KeyManager[]{manager},null,null);
        HttpsURLConnection connection=(HttpsURLConnection)url.openConnection();
        // Default platform trust anchors and hostname verification remain enabled.
        connection.setSSLSocketFactory(tls13Only?new Tls13Only(ssl.getSocketFactory()):ssl.getSocketFactory());
        connection.setInstanceFollowRedirects(false);
        connection.setConnectTimeout(15000);connection.setReadTimeout(15000);connection.setRequestMethod("HEAD");
        try {
            int code=connection.getResponseCode();java.security.cert.Certificate[] local=connection.getLocalCertificates();
            boolean sent=local!=null && local.length>0 && java.util.Arrays.equals(local[0].getPublicKey().getEncoded(),chain[0].getPublicKey().getEncoded());
            return "HTTPS "+code+" · "+(tls13Only?"TLS 1.3 · ":"")+connection.getCipherSuite()+"\n"+(sent?"Client certificate sent; TLS handshake succeeded.":"Client certificate was not sent. Check the server’s client-auth policy and the Android TLS provider’s signature support.");
        }finally{connection.disconnect();}
    }
    /** Force an actual TLS 1.3 handshake, without changing certificate or hostname verification. */
    private static final class Tls13Only extends SSLSocketFactory {
        private final SSLSocketFactory delegate;
        Tls13Only(SSLSocketFactory delegate){this.delegate=delegate;}
        private Socket configured(Socket socket)throws java.io.IOException {
            try{
                ((SSLSocket)socket).setEnabledProtocols(new String[]{"TLSv1.3"});
                return socket;
            }catch(RuntimeException e){
                try{socket.close();}catch(java.io.IOException failure){e.addSuppressed(failure);}
                throw new SSLException("This TLS provider cannot force TLS 1.3.",e);
            }
        }
        @Override public String[] getDefaultCipherSuites(){return delegate.getDefaultCipherSuites();}
        @Override public String[] getSupportedCipherSuites(){return delegate.getSupportedCipherSuites();}
        @Override public Socket createSocket()throws java.io.IOException{return configured(delegate.createSocket());}
        @Override public Socket createSocket(Socket s,String h,int p,boolean close)throws java.io.IOException{return configured(delegate.createSocket(s,h,p,close));}
        @Override public Socket createSocket(String h,int p)throws java.io.IOException{return configured(delegate.createSocket(h,p));}
        @Override public Socket createSocket(String h,int p,InetAddress l,int lp)throws java.io.IOException{return configured(delegate.createSocket(h,p,l,lp));}
        @Override public Socket createSocket(InetAddress a,int p)throws java.io.IOException{return configured(delegate.createSocket(a,p));}
        @Override public Socket createSocket(InetAddress a,int p,InetAddress l,int lp)throws java.io.IOException{return configured(delegate.createSocket(a,p,l,lp));}
    }
}
