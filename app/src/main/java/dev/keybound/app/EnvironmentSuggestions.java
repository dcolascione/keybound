package dev.keybound.app;

import android.content.Context;
import android.os.Build;
import android.provider.Settings;
import java.util.Locale;

/** Uses public device settings only; never build-host names or personal examples. */
final class EnvironmentSuggestions {
    static String deviceDescription(Context context){
        String name="";
        try{name=clean(Settings.Global.getString(context.getContentResolver(),Settings.Global.DEVICE_NAME));}catch(SecurityException ignored){}
        return description(name,Build.MANUFACTURER,Build.MODEL);
    }
    static String description(String deviceName,String manufacturer,String model){
        String name=clean(deviceName),make=clean(manufacturer),product=clean(model);
        String hardware=product.toLowerCase(Locale.ROOT).startsWith(make.toLowerCase(Locale.ROOT))?product:(make+" "+product).trim();
        String value=name.isEmpty()?hardware:hardware.isEmpty()||name.equalsIgnoreCase(hardware)||name.equalsIgnoreCase(product)?name:name+" ("+hardware+")";
        // OU has a 64-character limit. Keep the editable value valid, including supplementary Unicode.
        return value.codePointCount(0,value.length())<=64?value:value.substring(0,value.offsetByCodePoints(0,64));
    }
    private static String clean(String value){
        if(value==null||value.equalsIgnoreCase("unknown"))return "";
        StringBuilder out=new StringBuilder();value.codePoints().filter(c->!Character.isISOControl(c)&&!(c>=0xd800&&c<=0xdfff)).forEach(out::appendCodePoint);
        return out.toString().trim();
    }
}
