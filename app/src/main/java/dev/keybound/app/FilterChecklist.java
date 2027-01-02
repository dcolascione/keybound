package dev.keybound.app;

import android.content.Context;
import android.view.Gravity;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;

/** Shared filter dialog. Select a facet at the top and check any of its values.
 * Applying commits the draft atomically; cancel discards it. */
final class FilterChecklist {
    private FilterChecklist(){}

    static void show(Context context,String title,String[] labels,List<List<String>> choices,
                     FacetSelection selected,Runnable onApply){
        FacetSelection draft=selected.copy();
        LinearLayout form=new LinearLayout(context);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(dp(context,18),dp(context,8),dp(context,18),dp(context,8));
        TextView help=new TextView(context);
        help.setText("Choose any number in each group. None means Any.");
        help.setTextColor(KeyboundPalette.MUTED);help.setTextSize(14);GothicDecor.book(help);
        help.setPadding(0,0,0,dp(context,8));form.addView(help);
        List<Button> selectors=new ArrayList<>();
        for(int i=0;i<labels.length;i+=2){
            LinearLayout row=new LinearLayout(context);form.addView(row);
            for(int j=i;j<Math.min(i+2,labels.length);j++){
                Button button=new Button(context);button.setAllCaps(false);button.setTextSize(14);
                GothicDecor.book(button);button.setMinHeight(dp(context,56));
                button.setGravity(Gravity.CENTER);button.setContentDescription(labels[j]+" filter");
                LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,-2,1);
                lp.setMargins(dp(context,2),dp(context,2),dp(context,2),dp(context,2));
                row.addView(button,lp);selectors.add(button);
            }
        }
        TextView heading=new TextView(context);heading.setTextSize(18);GothicDecor.heading(heading);
        heading.setPadding(dp(context,4),dp(context,8),0,dp(context,3));form.addView(heading);
        form.addView(GothicDecor.frieze(context),new LinearLayout.LayoutParams(-1,dp(context,7)));
        ScrollView scroll=new ScrollView(context);
        LinearLayout list=new LinearLayout(context);list.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(list,new ScrollView.LayoutParams(-1,-2));
        form.addView(scroll,new LinearLayout.LayoutParams(-1,dp(context,240)));

        int[] active={0};
        Runnable headings=()->{
            for(int i=0;i<labels.length;i++){
                Button button=selectors.get(i);int count=draft.values(i).size();
                String state=count==0?"Any":count==1?"1 selected":count+" selected";
                button.setText(labels[i]+"\n"+state);
                button.setSelected(i==active[0]);
                button.setStateDescription(state+(i==active[0]?", open":""));
                button.setBackground(GothicDecor.key(context,i==active[0]?KeyboundPalette.OXBLOOD:KeyboundPalette.PANEL,i==active[0]));
            }
        };
        Runnable render=()->{
            headings.run();
            int facet=active[0];heading.setText(labels[facet]);list.removeAllViews();
            // Keep prior selections visible and removable if the diagnostic scan updates.
            LinkedHashSet<String> options=new LinkedHashSet<>(choices.get(facet));
            options.addAll(draft.values(facet));
            for(String value:options){
                CheckBox box=new CheckBox(context);box.setText(value);box.setTextSize(15);
                GothicDecor.book(box);box.setTextColor(KeyboundPalette.TEXT);
                box.setMinHeight(dp(context,48));
                box.setChecked(draft.values(facet).contains(value));
                box.setOnCheckedChangeListener((v,on)->{draft.set(facet,value,on);headings.run();});
                list.addView(box,new LinearLayout.LayoutParams(-1,-2));
            }
            if(options.isEmpty()){
                TextView empty=new TextView(context);empty.setText("No values available");
                empty.setTextColor(KeyboundPalette.MUTED);GothicDecor.book(empty);
                list.addView(empty);
            }
            int max=Math.min(dp(context,384),context.getResources().getDisplayMetrics().heightPixels/2);
            scroll.getLayoutParams().height=Math.min(max,dp(context,48)*Math.max(1,options.size()));
            scroll.requestLayout();scroll.scrollTo(0,0);
        };
        for(int i=0;i<selectors.size();i++){
            int facet=i;selectors.get(i).setOnClickListener(v->{if(active[0]!=facet){active[0]=facet;render.run();}});
        }
        render.run();
        new GothicDecor.Builder(context).setTitle(title).setView(form)
            .setPositiveButton("Apply",(dialog,which)->{selected.replaceFrom(draft);onApply.run();})
            .setNeutralButton("Clear filters",(dialog,which)->{selected.clear();onApply.run();})
            .setNegativeButton("Cancel",null).show();
    }

    private static int dp(Context c,int value){
        return Math.round(value*c.getResources().getDisplayMetrics().density);
    }
}
