package dev.keybound.app;

import android.app.AlertDialog;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.widget.ArrayAdapter;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.Spinner;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Consumer;

/** Signing profiles which passed the app's hardware enrollment probes. */
final class EnrollmentKeyPicker {
    private static final String[] FILTERS={"Algorithm","Backing","PQ category","Key size"};
    private EnrollmentKeyPicker() {}

    static void show(Context context,DeviceSupport support,EnrollmentKey selected,Consumer<EnrollmentKey> chose){
        LinearLayout panel=new LinearLayout(context);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(context,20),dp(context,6),dp(context,20),dp(context,8));
        TextView status=new TextView(context);status.setTypeface(android.graphics.Typeface.SERIF);status.setTextColor(KeyboundPalette.TEXT);status.setTextSize(15);status.setPadding(0,dp(context,5),0,dp(context,2));status.setAccessibilityLiveRegion(TextView.ACCESSIBILITY_LIVE_REGION_POLITE);
        panel.addView(GothicDecor.frieze(context),new LinearLayout.LayoutParams(-1,dp(context,44)));
        panel.addView(status);
        TextView warning=new TextView(context);warning.setText(KeyUse.P256_WARNING);warning.setTypeface(android.graphics.Typeface.SERIF);warning.setTextColor(0xffffb6a6);
        warning.setTextSize(14);warning.setPadding(0,dp(context,4),0,dp(context,4));panel.addView(warning);
        ListView list=new ListView(context);list.setChoiceMode(ListView.CHOICE_MODE_SINGLE);
        int height=Math.min(dp(context,340),context.getResources().getDisplayMetrics().heightPixels/3);
        panel.addView(list,new LinearLayout.LayoutParams(-1,height));
        String[] selectedFilters=new String[FILTERS.length];
        List<EnrollmentKey> keys=new ArrayList<>(),visible=new ArrayList<>();
        ArrayAdapter<String> labels=new GothicDecor.BookAdapter(context,android.R.layout.simple_list_item_single_choice);
        list.setAdapter(labels);
        AlertDialog dialog=new GothicDecor.Builder(context).setTitle("Choose a signing key").setView(panel)
            .setNeutralButton("Filters",null).setNegativeButton("Cancel",null).create();

        Runnable render=()->{
            visible.clear();
            for(EnrollmentKey key:keys){
                boolean matched=true;
                for(int i=0;i<FILTERS.length;i++){
                    if(selectedFilters[i]!=null&&!selectedFilters[i].equals(value(key,i))){matched=false;break;}
                }
                if(matched)visible.add(key);
            }
            labels.clear();list.clearChoices();
            for(int i=0;i<visible.size();i++){
                EnrollmentKey key=visible.get(i);
                labels.add(key.label);
                if(key.id.equals(selected.id))list.setItemChecked(i,true);
            }
            String caption=visible.isEmpty()?(keys.isEmpty()?"No supported signing keys found.":"No signing keys match these filters.")
                :visible.size()+" of "+keys.size()+" signing keys";
            if(support.running())caption=keys.isEmpty()?"Checking this device…":caption+" · checking this device…";
            if(support.error()!=null&&keys.isEmpty())caption="Device checks did not finish. In Device Support, tap Refresh.";
            status.setText(caption);
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setEnabled(!keys.isEmpty());
        };
        dialog.setOnShowListener(d->{
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v->filter(context,keys,selectedFilters,render));
            list.setOnItemClickListener((parent,view,position,id)->{
                if(position<visible.size()){chose.accept(visible.get(position));dialog.dismiss();}
            });
        });
        Handler main=new Handler(Looper.getMainLooper());
        Runnable observe=new Runnable(){
            private String report,error;
            private Boolean running;
            @Override public void run(){
                if(!dialog.isShowing())return;
                String now=support.report(),failure=support.error();
                if(running==null||running!=support.running()||!java.util.Objects.equals(report,now)||!java.util.Objects.equals(error,failure)){
                    report=now;error=failure;running=support.running();
                    keys.clear();keys.addAll(EnrollmentKey.available(report));
                    render.run();
                }
                if(support.running())main.postDelayed(this,350);
            }
        };
        dialog.setOnDismissListener(d->main.removeCallbacks(observe));
        dialog.show();GothicDecor.dress(dialog);
        support.start(false);
        observe.run();
    }

    private static String value(EnrollmentKey key,int index){
        switch(index){
            case 0:return key.algorithm;
            case 1:return key.backing;
            case 2:return key.pqCategory;
            case 3:return key.keySize;
            default:throw new AssertionError();
        }
    }
    private static void filter(Context context,List<EnrollmentKey> keys,String[] selected,Runnable render){
        LinearLayout form=new LinearLayout(context);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(dp(context,20),dp(context,8),dp(context,20),dp(context,8));
        List<Spinner> controls=new ArrayList<>();
        List<List<String>> values=new ArrayList<>();
        for(int i=0;i<FILTERS.length;i++){
            Set<String> unique=new TreeSet<>();
            for(EnrollmentKey key:keys)unique.add(value(key,i));
            List<String> choices=new ArrayList<>();choices.add("Any");choices.addAll(unique);values.add(choices);
            TextView title=new TextView(context);title.setText(FILTERS[i]);GothicDecor.book(title);form.addView(title);
            Spinner spinner=new Spinner(context);spinner.setContentDescription(FILTERS[i]);
            ArrayAdapter<String> adapter=new GothicDecor.BookAdapter(context,android.R.layout.simple_spinner_item,choices);
            adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
            spinner.setAdapter(adapter);spinner.setSelection(Math.max(0,choices.indexOf(selected[i])));
            controls.add(spinner);form.addView(spinner,new LinearLayout.LayoutParams(-1,dp(context,48)));
        }
        new GothicDecor.Builder(context).setTitle("Filter signing keys").setView(form)
            .setPositiveButton("Apply",(d,w)->{
                for(int i=0;i<selected.length;i++){
                    int at=controls.get(i).getSelectedItemPosition();
                    selected[i]=at>0?values.get(i).get(at):null;
                }
                render.run();
            }).setNeutralButton("Clear filters",(d,w)->{Arrays.fill(selected,null);render.run();})
            .setNegativeButton("Cancel",null).show();
    }
    private static int dp(Context context,int value){return Math.round(value*context.getResources().getDisplayMetrics().density);}
}
