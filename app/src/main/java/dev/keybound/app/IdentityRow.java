package dev.keybound.app;

/** Immutable worker-to-UI snapshot. Requested CSR subject and installed subject are separate. */
final class IdentityRow {
    final String alias,name,requestedCn,certificateSubject,stage,hardware,expires,details;
    final boolean hasKey,hasCsr,installed,p256;
    final int authMethod;
    IdentityRow(String alias,String name,String requestedCn,String certificateSubject,String stage,String hardware,String expires,String details,boolean hasKey,boolean hasCsr,boolean installed){
        this(alias,name,requestedCn,certificateSubject,stage,hardware,expires,details,hasKey,hasCsr,installed,false,0);
    }
    IdentityRow(String alias,String name,String requestedCn,String certificateSubject,String stage,String hardware,String expires,String details,boolean hasKey,boolean hasCsr,boolean installed,boolean p256,int authMethod){
        this.p256=p256;this.authMethod=authMethod;
        this.alias=alias;this.name=name;this.requestedCn=requestedCn;this.certificateSubject=certificateSubject;
        this.stage=stage;this.hardware=hardware;this.expires=expires;this.details=details;
        this.hasKey=hasKey;this.hasCsr=hasCsr;this.installed=installed;
    }
}
