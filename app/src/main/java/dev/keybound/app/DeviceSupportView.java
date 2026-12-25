package dev.keybound.app;

import android.app.AlertDialog;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ArrayAdapter;
import android.widget.Spinner;
import android.widget.ScrollView;
import android.widget.ProgressBar;
import android.util.TypedValue;
import android.text.TextUtils;
import android.widget.TableLayout;
import android.widget.TableRow;
import android.widget.TextView;
import java.text.DateFormat;
import java.time.Instant;
import java.util.*;
import org.json.*;

final class DeviceSupportView extends LinearLayout {
    private static final int INK=KeyboundPalette.TEXT, MUTED=KeyboundPalette.MUTED, CARD=KeyboundPalette.PANEL,
        ALTERNATE=KeyboundPalette.ALTERNATE, LINE=KeyboundPalette.SEAM, PASS=0xffbdd9a7, FAIL=0xffffbab0;
    private final TextView status;
    private final ProgressBar scanProgress;
    private final TextView filter;
    private final TextView matchCount;
    private final String[] selected=new String[4];
    private static final String[] FILTER_LABELS={"Algorithm","Role","PQ category","Key size"};
    private final TableLayout table;
    private final List<Row> rows=new ArrayList<>();
    private String cachedJson;
    private int sort=-1;
    private boolean descending;

    DeviceSupportView(Context context){
        super(context);
        setOrientation(VERTICAL);
        setPadding(dp(10),dp(8),dp(10),dp(4));
        setBackgroundColor(KeyboundPalette.INK);
        TextView title=text("Device Support",24,KeyboundPalette.BRASS);
        title.setGravity(Gravity.CENTER);
        title.setTypeface(Typeface.create("serif",Typeface.BOLD));
        title.setPadding(dp(8),dp(8),dp(8),dp(8));
        title.setBackground(panel(KeyboundPalette.OXBLOOD,KeyboundPalette.SEAM));
        addView(title,new LayoutParams(-1,-2));
        View glass=new View(context){
            private final android.graphics.Paint paint=new android.graphics.Paint();
            @Override protected void onDraw(android.graphics.Canvas canvas){
                int[] colors={0xff744157,0xffd6943e,0xff874535,0xffa15d67,0xff593447};
                int width=dp(16);
                for(int x=0,i=0;x<getWidth();x+=width,i++){
                    paint.setColor(colors[i%colors.length]);
                    canvas.drawRect(x,0,Math.min(x+width-dp(1),getWidth()),getHeight(),paint);
                }
            }
        };
        addView(glass,new LayoutParams(-1,dp(4)));
        LinearLayout intro=new LinearLayout(context);
        intro.setGravity(Gravity.CENTER_VERTICAL);
        status=text("",13,MUTED);
        status.setPadding(dp(4),dp(5),dp(4),dp(5));
        intro.addView(status,new LayoutParams(0,-2,1));
        TextView info=text("ⓘ",22,INK);
        info.setGravity(Gravity.CENTER);
        info.setContentDescription("About hardware and software");
        info.setBackground(ripple());
        info.setFocusable(true);
        intro.addView(info,new LayoutParams(dp(48),dp(48)));
        info.setOnClickListener(v->new AlertDialog.Builder(getContext()).setTitle("Key backends")
            .setMessage("TEE: An isolated environment on the phone’s main processor.\n\n"
                +"StrongBox: A dedicated security chip, separate from the main processor.\n\n"
                +"Software: A regular cryptographic provider, without an isolated key store.")
            .setPositiveButton("OK",null).show());
        addView(intro);
        scanProgress=new ProgressBar(context,null,android.R.attr.progressBarStyleHorizontal);
        scanProgress.setProgressTintList(ColorStateList.valueOf(KeyboundPalette.BRASS));
        scanProgress.setProgressBackgroundTintList(ColorStateList.valueOf(KeyboundPalette.SEAM));
        scanProgress.setIndeterminateTintList(ColorStateList.valueOf(KeyboundPalette.BRASS));
        scanProgress.setVisibility(View.GONE);
        scanProgress.setContentDescription("Device scan progress");
        addView(scanProgress,new LayoutParams(-1,dp(9)));
        LinearLayout filterBar=new LinearLayout(context);
        filterBar.setGravity(Gravity.CENTER_VERTICAL);
        filter=text("Filters",14,INK);
        filter.setTypeface(null,Typeface.BOLD);
        filter.setPadding(dp(12),0,dp(12),0);
        filter.setMinHeight(dp(48));
        filter.setGravity(Gravity.CENTER_VERTICAL);
        filter.setBackground(panel(KeyboundPalette.OXBLOOD,LINE));
        filter.setFocusable(true);
        filter.setOnClickListener(v->showFilters());
        filterBar.setPadding(dp(2),dp(4),dp(2),dp(4));
        filterBar.addView(filter);
        matchCount=text("",12,MUTED);
        matchCount.setGravity(Gravity.END|Gravity.CENTER_VERTICAL);
        filterBar.addView(matchCount,new LayoutParams(0,-2,1));
        addView(filterBar);
        updateFilterCount(0);
        LinearLayout legend=new LinearLayout(context);
        legend.setOrientation(VERTICAL);
        legend.setPadding(dp(2),dp(2),dp(2),dp(6));
        legend(legend,new String[]{"✓ Pass","× Fail","! Timed out"},new int[]{PASS,FAIL,0xffefc886});
        legend(legend,new String[]{"— Unavailable","· Not run"},new int[]{MUTED,MUTED});
        addView(legend);
        ScrollView scroll=new ScrollView(context);
        addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
        table=new TableLayout(context);
        table.setColumnStretchable(0,true);
        table.setColumnShrinkable(0,true);
        scroll.setFillViewport(true);
        scroll.addView(table,new ScrollView.LayoutParams(-1,-2));
        TextView footer=text("Tap a heading to sort or a profile for details.",12,MUTED);
        footer.setPadding(dp(2),dp(5),dp(2),dp(3));
        addView(footer);
    }

    void update(String json,boolean running,String error,String progress){
        String date="";
        int warnings=0;
        if(json!=null){
            try{
                JSONObject report=new JSONObject(json);
                date=DateFormat.getDateTimeInstance(DateFormat.MEDIUM,DateFormat.SHORT)
                    .format(Date.from(Instant.parse(report.getString("tested_at"))));
                warnings=report.getJSONArray("warnings").length();
                if(!json.equals(cachedJson)){
                    List<Row> decoded=new ArrayList<>();
                    JSONArray profiles=report.getJSONArray("profiles");
                    for(int i=0;i<profiles.length();i++)decoded.add(new Row(profiles.getJSONObject(i)));
                    rows.clear();rows.addAll(decoded);cachedJson=json;renderTable();
                }
            }catch(JSONException | java.time.DateTimeException e){
                status.setText("Could not display test results. Use Refresh to try again.");
                return;
            }
        }
        String caption=running?(date.isEmpty()?"Testing this device…":"Refreshing… Showing results from "+date)
            :date.isEmpty()?"No tests have finished yet.":"Tested "+date;
        scanProgress.setVisibility(running?View.VISIBLE:View.GONE);
        if(running){
            java.util.regex.Matcher count=java.util.regex.Pattern.compile("^([0-9]+)/([0-9]+)\\s*·\\s*(.*)$")
                .matcher(progress==null?"":progress);
            if(count.matches()){
                int done=Integer.parseInt(count.group(1)), total=Integer.parseInt(count.group(2));
                scanProgress.setIndeterminate(false);
                scanProgress.setMax(Math.max(1,total));
                scanProgress.setProgress(Math.min(done,total));
                scanProgress.setContentDescription("Device scan progress: "+done+" of "+total+" checks complete");
                caption+="\n"+done+" of "+total+" checks complete";
                if(!count.group(3).isEmpty())caption+=" · "+count.group(3);
            }else{
                scanProgress.setIndeterminate(true);
                scanProgress.setContentDescription("Preparing device scan");
                if(progress!=null)caption+="\n"+progress;
            }
        }
        if(warnings>0)caption+="\nSome checks reported warnings. See exported JSON.";
        if(error!=null)caption+="\n"+error;
        status.setText(caption);
    }

    private void showFilters(){
        LinearLayout form=new LinearLayout(getContext());form.setOrientation(VERTICAL);
        form.setPadding(dp(24),dp(12),dp(24),dp(8));
        List<Spinner> controls=new ArrayList<>();
        List<List<String>> values=new ArrayList<>();
        for(int i=0;i<FILTER_LABELS.length;i++){
            Set<String> unique=i==3?new TreeSet<>((a,b)->{
                if(a.equals(b))return 0;
                if(a.equals("Not applicable"))return 1;
                if(b.equals("Not applicable"))return -1;
                return Integer.compare(Integer.parseInt(a.split(" ")[0]),Integer.parseInt(b.split(" ")[0]));
            }):new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
            for(Row row:rows)unique.add(row.filterValue(i));
            List<String> options=new ArrayList<>();options.add("Any");options.addAll(unique);values.add(options);
            TextView label=text(FILTER_LABELS[i],14,INK);form.addView(label);
            Spinner spinner=new Spinner(getContext());
            spinner.setContentDescription(FILTER_LABELS[i]);
            ArrayAdapter<String> adapter=new ArrayAdapter<>(getContext(),android.R.layout.simple_spinner_item,options);
            adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);spinner.setAdapter(adapter);
            spinner.setSelection(selected[i]==null?0:Math.max(0,options.indexOf(selected[i])));
            controls.add(spinner);form.addView(spinner,new LayoutParams(-1,dp(48)));
        }
        new AlertDialog.Builder(getContext()).setTitle("Filter device support").setView(form)
            .setPositiveButton("Apply",(d,w)->{
                for(int i=0;i<selected.length;i++){
                    int at=controls.get(i).getSelectedItemPosition();
                    selected[i]=at>0?values.get(i).get(at):null;
                }
                renderTable();
            }).setNeutralButton("Clear filters",(d,w)->{Arrays.fill(selected,null);renderTable();})
            .setNegativeButton("Cancel",null).show();
    }
    private void updateFilterCount(int visible){
        int active=0;
        for(String choice:selected)if(choice!=null)active++;
        filter.setText(active==0?"Filters":"Filters ("+active+")");
        filter.setEnabled(!rows.isEmpty());
        matchCount.setText(rows.isEmpty()?"":active==0?visible+" profiles":visible+" of "+rows.size()+" profiles");
    }
    private void renderTable(){
        table.removeAllViews();
        TableRow heading=new TableRow(getContext());
        heading.setBackgroundColor(KeyboundPalette.OXBLOOD);
        String[] labels={"Profile","TEE","StrongBox","Software"};
        for(int i=0;i<labels.length;i++){
            final int column=i;
            String suffix=sort==i?(descending?" ↓":" ↑"):"";
            TextView cell=text(labels[i]+suffix, i==0?14:12, KeyboundPalette.BRASS);
            if(i!=0){
                cell.setMaxLines(1);
                cell.setHorizontallyScrolling(false);
                cell.setAutoSizeTextTypeUniformWithConfiguration(8,13,1,TypedValue.COMPLEX_UNIT_SP);
            }
            cell.setTypeface(Typeface.create(i==0?"serif":"sans-serif-condensed",Typeface.BOLD));
            cell.setContentDescription("Sort by "+labels[i]+(sort==i?(descending?", descending":", ascending"):""));
            cell.setBackground(ripple());
            cell.setFocusable(true);
            cell.setOnClickListener(v->{
                if(sort==column)descending=!descending;
                else{sort=column;descending=false;}
                renderTable();
            });
            addCell(heading,cell,i);
        }
        table.addView(heading);
        List<Row> visible=new ArrayList<>();
        for(Row row:rows){
            boolean include=true;
            for(int i=0;i<selected.length;i++)if(selected[i]!=null&&!selected[i].equals(row.filterValue(i)))include=false;
            if(include)visible.add(row);
        }
        updateFilterCount(visible.size());
        if(visible.isEmpty()){
            TableRow empty=new TableRow(getContext());
            TextView note=text("No matching profiles",14,MUTED);note.setPadding(dp(10),dp(16),dp(10),dp(16));
            TableRow.LayoutParams span=new TableRow.LayoutParams(-1,-2);span.span=4;
            empty.addView(note,span);table.addView(empty);
        }
        if(sort==0){
            Comparator<Row> order=Comparator.comparing(r->r.profile,String.CASE_INSENSITIVE_ORDER);
            visible.sort(descending?order.reversed():order);
        }else if(sort>0){
            final int column=sort;
            Comparator<Row> order=Comparator.comparingInt(r->r.result(column).passed?0:1);
            if(descending)order=order.reversed();
            visible.sort(order.thenComparing(r->r.profile,String.CASE_INSENSITIVE_ORDER));
        }
        int idx=0;
        for(Row item:visible){
            TableRow row=new TableRow(getContext());
            row.setBackgroundColor(idx++%2==0?CARD:ALTERNATE);
            TextView details=text(item.profile+" ›",13,INK);details.setBackground(ripple());details.setFocusable(true);
            details.setContentDescription("Show test results for "+item.profile);
            details.setMaxLines(2);details.setEllipsize(TextUtils.TruncateAt.END);
            details.setOnClickListener(v->showDetails(item));addCell(row,details,0);
            addCell(row, resultCell(item.profile,"TEE",item.tee),1);
            addCell(row, resultCell(item.profile,"StrongBox",item.strongbox),2);
            addCell(row, resultCell(item.profile,"Software",item.software),3);
            table.addView(row);
        }
    }
    private void showDetails(Row row){
        new AlertDialog.Builder(getContext()).setTitle(row.profile)
            .setMessage(row.tee.describe("TEE")+"\n\n"+row.strongbox.describe("StrongBox")
                +"\n\n"+row.software.describe("Software"))
            .setPositiveButton("OK",null).show();
    }
    private TextView resultCell(String profile,String backend,Result result){
        String label=result.label();
        String mark=switch(result.outcome){
            case "pass" -> "✓";
            case "timeout" -> "!";
            case "unavailable" -> "—";
            case "not_run" -> "·";
            default -> "×";
        };
        TextView cell=text(mark,20,result.passed?PASS:result.outcome.equals("fail")?FAIL:
            result.outcome.equals("timeout")?0xffefc886:MUTED);
        cell.setTypeface(null,Typeface.BOLD);
        cell.setBackground(ripple());cell.setFocusable(true);
        cell.setOnClickListener(v->{
            for(Row row:rows)if(row.profile.equals(profile)){showDetails(row);break;}
        });
        cell.setContentDescription(profile+", "+backend+": "+label);
        return cell;
    }
    private void addCell(TableRow row,TextView cell,int column){
        cell.setGravity(column==0?Gravity.CENTER_VERTICAL:Gravity.CENTER);
        cell.setPadding(dp(column==0?8:1),dp(4),dp(column==0?5:1),dp(4));
        cell.setMinHeight(dp(42));
        row.addView(cell,new TableRow.LayoutParams(column==0?-2:dp(column==1?53:72),-2));
    }
    private void legend(LinearLayout row,String[] labels,int[] colors){
        LinearLayout line=new LinearLayout(getContext());
        for(int i=0;i<labels.length;i++){
            TextView item=text(labels[i],12,colors[i]);
            item.setGravity(Gravity.CENTER);
            item.setPadding(0,dp(2),0,dp(2));
            line.addView(item,new LayoutParams(0,-2,1));
        }
        row.addView(line,new LayoutParams(-1,-2));
    }
    private GradientDrawable panel(int fill,int stroke){
        GradientDrawable drawable=new GradientDrawable();
        drawable.setColor(fill);drawable.setCornerRadius(dp(5));drawable.setStroke(dp(1),stroke);
        return drawable;
    }
    private TextView text(String value,int size,int color){
        TextView view=new TextView(getContext());
        view.setText(value);view.setTextSize(size);view.setTextColor(color);
        return view;
    }
    private RippleDrawable ripple(){
        GradientDrawable mask=new GradientDrawable();
        mask.setColor(Color.WHITE);
        return new RippleDrawable(ColorStateList.valueOf(0x35e5cda0),null,mask);
    }
    private int dp(int value){return Math.round(value*getResources().getDisplayMetrics().density);}

    private static final class Row {
        final String profile,algorithm,role,pq,size;
        final Result tee,strongbox,software;
        Row(JSONObject row)throws JSONException{
            profile=row.getString("profile");
            algorithm=row.getString("algorithm");
            String operation=row.getString("operation");
            switch(operation){
                case "sign": role="Signing"; break;
                case "agree": role="Key agreement"; break;
                case "cipher": role="Encryption"; break;
                case "mac": role="Message authentication"; break;
                default: role=operation;
            }
            pq=row.getString("pq_category");
            size=row.isNull("key_size_bits")?"Not applicable":row.getInt("key_size_bits")+" bits";
            tee=new Result(row.getJSONObject("tee"));
            strongbox=new Result(row.getJSONObject("strongbox"));
            software=new Result(row.getJSONObject("software"));
        }
        String filterValue(int column){
            switch(column){case 0:return algorithm;case 1:return role;case 2:return pq;default:return size;}
        }
        Result result(int column){return column==1?tee:column==2?strongbox:software;}
    }
    private static final class Result {
        final boolean passed;
        final String detail,outcome;
        Result(JSONObject value)throws JSONException{
            passed=value.getBoolean("passed");
            detail=value.getString("detail");
            outcome=value.optString("outcome",passed?"pass":"fail");
        }
        String label(){
            switch(outcome){
                case "pass":return "Passed";
                case "timeout":return "Timed out";
                case "not_run":return "Not run";
                case "unavailable":return "Unavailable";
                default:return "Failed";
            }
        }
        String describe(String backend){return backend+" · "+label()+"\n"+detail;}
    }
}
