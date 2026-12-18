package dev.keybound.app;

import android.app.*;
import android.content.*;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.*;
import android.security.KeyChain;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.util.*;

public final class MainActivity extends Activity {
    private static final int APPROVE=10,EXPORT=11,IMPORT=12,EXPORT_SUPPORT=13,NOTIFY_CSR=14;
    private static final int BG=0xff0c1420,CARD=0xff162231,TEXT=0xffedf4fa,MUTED=0xffa5b7c8,ACCENT=0xff65e3c1;
    private KeyboundApp app;
    private LinearLayout identities,detail;
    private TextView approvalState,detailTitle,detailState,detailInfo,detailWarning,status;
    private EditText url;
    private CheckBox tls13Only;
    private Button approve,add,create,csr,bundle,importCert,picker,probe,delete,authenticate,markSent,abortCsr,exportCertificate,viewCertificate;
    private final List<View> controls=new ArrayList<>();
    private String exportKind="csr",exportAlias,importAlias;
    private Runnable update,updateSupport;
    private AlertDialog resultDialog,importDialog,deviceSupportDialog;
    private DeviceSupportView deviceSupportView;
    private String pendingSupportExport;
    private KeyboundApp.Result displayedResult;
    private KeyboundApp.ImportReview displayedImport;

    @Override public void onCreate(Bundle saved){
        super.onCreate(saved);app=(KeyboundApp)getApplication();
        selectPending(getIntent());
        if(saved!=null){pendingSupportExport=saved.getString("pendingSupportExport");exportKind=saved.getString("exportKind","csr");exportAlias=saved.getString("exportAlias");importAlias=saved.getString("importAlias");app.selectedAlias=saved.getString("selectedAlias",app.selectedAlias);app.approvalInFlight=saved.getBoolean("approvalInFlight",app.approvalInFlight);}
        LinearLayout root=new LinearLayout(this);root.setOrientation(LinearLayout.VERTICAL);root.setBackgroundColor(BG);
        root.setOnApplyWindowInsetsListener((v,insets)->{android.graphics.Insets bars=insets.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout());v.setPadding(bars.left,bars.top,bars.right,bars.bottom);return insets;});
        ScrollView scroll=new ScrollView(this);scroll.setFillViewport(true);root.addView(scroll);
        LinearLayout content=new LinearLayout(this);content.setOrientation(LinearLayout.VERTICAL);content.setPadding(dp(20),dp(24),dp(20),dp(32));scroll.addView(content);
        LinearLayout heading=new LinearLayout(this);heading.setGravity(Gravity.CENTER_VERTICAL);content.addView(heading);
        TextView title=text("Keybound",36,TEXT);title.setTypeface(null,Typeface.BOLD);heading.addView(title,new LinearLayout.LayoutParams(0,-2,1));
        Button menu=new Button(this);menu.setText("☰");menu.setContentDescription("Menu");heading.addView(menu);
        menu.setOnClickListener(v->{
            PopupMenu popup=new PopupMenu(this,menu);
            popup.getMenu().add(0,1,0,"Device Support");popup.getMenu().add(0,2,1,"Settings");popup.getMenu().add(0,3,2,"About Keybound");
            popup.setOnMenuItemClickListener(item->{switch(item.getItemId()){
                case 1: showDeviceSupport();break;
                case 2: showSettings();break;
                case 3: showAbout();break;
            }return true;});popup.show();
        });
        content.addView(text("Hardware-bound client identities",16,MUTED));
        LinearLayout authorization=card(content);approvalState=text("Checking Android approval…",14,ACCENT);authorization.addView(approvalState);
        approve=button(authorization,"Approve Keybound in Android",()->app.requestApproval(null));
        LinearLayout list=card(content);list.addView(text("Identities",23,TEXT));
        list.addView(text("Each identity has its own key, CSR, and certificate. Select an identity to continue its enrollment or manage it.",13,MUTED));
        identities=new LinearLayout(this);identities.setOrientation(LinearLayout.VERTICAL);list.addView(identities);
        add=button(list,"+ Add identity",()->showSubjectDialog(null));
        detail=card(content);detailTitle=text("",22,TEXT);detail.addView(detailTitle);
        detailState=text("",14,ACCENT);detail.addView(detailState);
        detailWarning=text(KeyUse.P256_WARNING,14,0xffffb6a6);detail.addView(detailWarning);
        detailInfo=text("",13,MUTED);detailInfo.setTextIsSelectable(true);detail.addView(detailInfo);
        authenticate=button(detail,"Authenticate for this key…",()->{IdentityRow row=selected();if(row!=null)authenticate(row.authMethod);});
        create=button(detail,"Certificate wizard…",()->{IdentityRow row=selected();if(row==null)return;if(row.hasKey)showSubjectDialog(row);else app.requestApproval(row.alias);});
        csr=button(detail,"Export CSR",()->export(selectedAlias(),"csr"));
        bundle=button(detail,"Export enrollment bundle",()->export(selectedAlias(),"bundle"));
        markSent=button(detail,"Mark CSR as sent",()->{
            IdentityStore store=app.catalog.store(selectedAlias());
            app.runWithDialog("Recording sent request…",()->{store.markCsrSent();return "Waiting for your CA. Import the signed certificate here when it arrives."+
                (CsrReminders.enabled(this)?" Keybound will remind you after 24 hours if it is still pending.":" You can enable 24-hour reminders in Settings.");});
        });
        abortCsr=button(detail,"Abort pending CSR…",()->{
            IdentityStore store=app.catalog.store(selectedAlias());
            new AlertDialog.Builder(this).setTitle("Abort this certificate request?")
                .setMessage("This clears the pending CSR and its reminder. Your key and any installed certificate stay in place. Cancel the request separately with your CA if you sent it.")
                .setNegativeButton("Keep request",null).setPositiveButton("Abort CSR",(d,w)->
                    app.runWithDialog("Aborting CSR…",()->{store.abortCsr();return "CSR aborted. No key or installed certificate was deleted.";})).show();
        });
        viewCertificate=button(detail,"View installed certificate",this::viewInstalledCertificate);
        exportCertificate=button(detail,"Export installed certificate",()->export(selectedAlias(),"certificate"));
        importCert=button(detail,"Import issued certificate",()->{
            importAlias=selectedAlias();
            startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*").addCategory(Intent.CATEGORY_OPENABLE),IMPORT);
        });
        detail.addView(text("For a CA request: export the CSR, send it to your CA, mark it sent, then import the signed certificate here.",13,MUTED));
        picker=button(detail,"Test system certificate picker",this::testPicker);
        url=input(detail,"HTTPS test endpoint (optional)","",104);url.setHint("https://private.example.com/");
        tls13Only=new CheckBox(this);tls13Only.setId(105);tls13Only.setText("Require TLS 1.3 for the HTTPS test");
        tls13Only.setTextColor(TEXT);detail.addView(tls13Only);controls.add(tls13Only);
        probe=button(detail,"Test HTTPS client authentication",()->{
            String alias=selectedAlias(),target=url.getText().toString().trim();
            boolean exact=tls13Only.isChecked();
            app.runWithDialog("Testing HTTPS for selected identity…",()->TlsProbe.test(app,alias,target,exact));
        });
        delete=button(detail,"Delete this identity…",this::deleteSelected);
        LinearLayout activity=card(content);activity.addView(text("ACTIVITY",12,ACCENT));status=text("",14,TEXT);status.setTextIsSelectable(true);activity.addView(status);
        content.addView(text("Keep Keybound installed. Removing it or revoking its credential-management role can remove its keys. Exported bundles contain no private key.\n\nKeybound "+installedVersion()+" · Android KeyChain",12,MUTED));
        setContentView(root);root.requestApplyInsets();update=this::render;app.listener=new java.lang.ref.WeakReference<>(update);updateSupport=this::updateDeviceSupport;
        app.supportListener=new java.lang.ref.WeakReference<>(updateSupport);render();
        app.deviceSupport.start(false);
    }
    private void selectPending(Intent intent){
        if(intent==null)return;
        String alias=intent.getStringExtra(CsrReminders.SELECT);
        if(alias!=null&&app.catalog.aliases().contains(alias))app.selectedAlias=alias;
    }
    @Override protected void onNewIntent(Intent intent){super.onNewIntent(intent);setIntent(intent);selectPending(intent);render();}
    private void showAbout(){
        new AlertDialog.Builder(this).setTitle("About Keybound")
            .setMessage("Keybound "+installedVersion()+"\n\nCreate hardware-bound client identities in Android KeyChain. Private keys stay on this device. Exported CSRs, certificates, and attestation bundles contain public material only.\n\nOpen source · BSD 3-Clause")
            .setNeutralButton("Source code",(d,w)->{
                try{startActivity(new Intent(Intent.ACTION_VIEW,Uri.parse("https://github.com/dcolascione/keybound")));}
                catch(ActivityNotFoundException ignored){app.showResult("Source: https://github.com/dcolascione/keybound");}
            }).setPositiveButton("Close",null).show();
    }
    private void showSettings(){
        new AlertDialog.Builder(this).setTitle("Settings").setMultiChoiceItems(
            new String[]{"Remind me 24 hours after I mark a CSR as sent"},new boolean[]{CsrReminders.enabled(this)},
            (d,i,checked)->{
                if(checked&&Build.VERSION.SDK_INT>=33&&checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)!=android.content.pm.PackageManager.PERMISSION_GRANTED){
                    d.dismiss();requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS},NOTIFY_CSR);
                }else setReminders(checked);
            })
            .setNeutralButton("Android notifications",(d,w)->startActivity(new Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE,getPackageName())))
            .setPositiveButton("Done",null).show();
    }
    private void setReminders(boolean enabled){
        app.catalog.prefs.edit().putBoolean(CsrReminders.ENABLED,enabled).apply();
        app.worker.execute(()->CsrReminders.refresh(app));
    }
    @Override public void onRequestPermissionsResult(int request,String[] permissions,int[] results){
        super.onRequestPermissionsResult(request,permissions,results);
        if(request!=NOTIFY_CSR)return;
        boolean granted=results.length>0&&results[0]==android.content.pm.PackageManager.PERMISSION_GRANTED;
        setReminders(granted);
        if(!granted)app.showResult("Notifications weren’t allowed. CSR reminders are off. You can allow notifications in Android settings and retry.");
    }
    private void showDeviceSupport(){
        deviceSupportView=new DeviceSupportView(this);
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle("Device Support").setView(deviceSupportView)
            .setPositiveButton("Close",null).setNeutralButton("Refresh",null)
            .setNegativeButton("Export JSON",null).create();
        dialog.setOnDismissListener(d->{deviceSupportDialog=null;deviceSupportView=null;});
        deviceSupportDialog=dialog;dialog.show();
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v->app.deviceSupport.start(true));
        dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setOnClickListener(v->{
            pendingSupportExport=app.deviceSupport.report();
            if(pendingSupportExport==null)return;
            startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("application/json").putExtra(Intent.EXTRA_TITLE,"keybound-device-support.json"),EXPORT_SUPPORT);
        });
        updateDeviceSupport();
    }
    private void updateDeviceSupport(){
        if(deviceSupportDialog==null)return;
        DeviceSupport support=app.deviceSupport;
        deviceSupportView.update(support.report(),support.running(),support.error(),support.progress());
        deviceSupportDialog.getButton(AlertDialog.BUTTON_NEUTRAL).setEnabled(!support.running());
        deviceSupportDialog.getButton(AlertDialog.BUTTON_NEGATIVE).setEnabled(support.report()!=null&&!support.running());
    }
    private String installedVersion(){
        try{return getPackageManager().getPackageInfo(getPackageName(),0).versionName;}
        catch(android.content.pm.PackageManager.NameNotFoundException e){return "(version unavailable)";}
    }
    static int promptAuthenticators(int method){
        return ((method&KeyUse.PIN)!=0?android.hardware.biometrics.BiometricManager.Authenticators.DEVICE_CREDENTIAL:0)
            | ((method&KeyUse.BIOMETRIC)!=0?android.hardware.biometrics.BiometricManager.Authenticators.BIOMETRIC_STRONG:0);
    }
    private void authenticate(int method){
        if(method==0)return;
        android.hardware.biometrics.BiometricPrompt.Builder builder=new android.hardware.biometrics.BiometricPrompt.Builder(this)
            .setTitle("Authenticate for Keybound").setSubtitle("Starts this identity’s authentication window")
            .setAllowedAuthenticators(promptAuthenticators(method));
        if(method==KeyUse.BIOMETRIC)builder.setNegativeButton("Cancel",getMainExecutor(),(dialog,which)->{});
        try{
            builder.build().authenticate(new CancellationSignal(),getMainExecutor(),new android.hardware.biometrics.BiometricPrompt.AuthenticationCallback(){
                @Override public void onAuthenticationSucceeded(android.hardware.biometrics.BiometricPrompt.AuthenticationResult result){
                    app.message="Authenticated. Create the CSR or run the test before the window expires.";app.notifyUi();
                }
                @Override public void onAuthenticationError(int code,CharSequence message){app.message=message.toString();app.notifyUi();}
            });
        }catch(RuntimeException e){app.showResult("Authentication unavailable: "+KeyboundApp.error(e));}
    }
    @Override protected void onResume(){super.onResume();if(!app.isBusy())app.run(null,()->{CsrReminders.refresh(app);return null;});}
    @Override protected void onDestroy(){
        if(app.listener.get()==update)app.listener.clear();
        if(app.supportListener.get()==updateSupport)app.supportListener.clear();
        if(resultDialog!=null)resultDialog.dismiss();if(importDialog!=null)importDialog.dismiss();if(deviceSupportDialog!=null)deviceSupportDialog.dismiss();super.onDestroy();
    }
    @Override protected void onSaveInstanceState(Bundle saved){
        super.onSaveInstanceState(saved);saved.putString("pendingSupportExport",pendingSupportExport);saved.putString("exportKind",exportKind);saved.putString("exportAlias",exportAlias);saved.putString("importAlias",importAlias);
        saved.putString("selectedAlias",app.selectedAlias);saved.putBoolean("approvalInFlight",app.approvalInFlight);
    }
    private IdentityRow selected(){for(IdentityRow row:app.rows)if(row.alias.equals(app.selectedAlias))return row;return null;}
    private String selectedAlias(){IdentityRow row=selected();if(row==null)throw new IllegalStateException("Select an identity first.");return row.alias;}
    private boolean occupied(){return app.isBusy()||app.approvalInFlight||app.approvalReady!=null||app.pickerWaiting||app.pickerReady!=null;}
    private void render(){
        updateDeviceSupport();
        boolean busy=occupied();for(View control:controls)control.setEnabled(!busy);
        approvalState.setText(app.managed?"Approved by Android · personal credential manager":"Android approval is required to generate a key. You can start the wizard first.");
        approve.setVisibility(app.managed?View.GONE:View.VISIBLE);add.setEnabled(!busy);status.setText(app.message);
        if(selected()==null&&!app.rows.isEmpty())app.selectedAlias=app.rows.get(0).alias;
        identities.removeAllViews();
        if(app.rows.isEmpty())identities.addView(text("No identities yet. Add one to request a CA certificate or create a self-signed certificate.",14,MUTED));
        for(IdentityRow row:app.rows){
            LinearLayout item=new LinearLayout(this);item.setOrientation(LinearLayout.VERTICAL);item.setPadding(dp(12),dp(12),dp(12),dp(12));
            GradientDrawable background=new GradientDrawable();background.setColor(row.alias.equals(app.selectedAlias)?0xff223c48:BG);background.setCornerRadius(dp(10));item.setBackground(background);
            TextView name=text(row.name,17,TEXT);name.setTypeface(null,Typeface.BOLD);item.addView(name);
            item.addView(text("CN: "+row.requestedCn,13,MUTED));item.addView(text(row.stage,14,ACCENT));
            item.addView(text(row.hardware+" · Expires "+row.expires,12,MUTED));
            item.setContentDescription(row.name+", "+row.stage+", "+row.hardware);item.setFocusable(true);item.setEnabled(!busy);
            item.setOnClickListener(v->{app.selectedAlias=row.alias;render();});
            LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);lp.topMargin=dp(10);identities.addView(item,lp);
        }
        IdentityRow row=selected();detail.setVisibility(row==null?View.GONE:View.VISIBLE);
        if(row!=null){
            detailTitle.setText(row.name);detailState.setText(row.stage);detailInfo.setText(row.details);
            detailWarning.setVisibility(row.p256?View.VISIBLE:View.GONE);
            authenticate.setVisibility(row.hasKey&&row.authMethod!=0?View.VISIBLE:View.GONE);
            authenticate.setEnabled(!busy);
            create.setText(row.hasKey?"Certificate wizard…":"Finish creating identity…");create.setEnabled(!busy&&app.managed&&!row.hasCsr);
            boolean sent=row.hasCsr&&app.catalog.store(row.alias).sentAt()>0;
            markSent.setVisibility(row.hasCsr&&!sent?View.VISIBLE:View.GONE);
            abortCsr.setVisibility(row.hasCsr?View.VISIBLE:View.GONE);
            viewCertificate.setVisibility(row.installed?View.VISIBLE:View.GONE);
            exportCertificate.setVisibility(row.installed?View.VISIBLE:View.GONE);
            csr.setVisibility(row.hasCsr?View.VISIBLE:View.GONE);
            bundle.setVisibility(row.hasCsr?View.VISIBLE:View.GONE);
            importCert.setEnabled(!busy&&row.hasKey);
            picker.setEnabled(!busy&&row.hasKey);probe.setEnabled(!busy&&row.installed);delete.setEnabled(!busy);
        }
        renderDialogs();
        if(hasWindowFocus()&&!app.isBusy()&&!isFinishing()&&!isDestroyed()){
            if(app.approvalReady!=null&&!app.approvalInFlight){
                android.security.AppUriAuthenticationPolicy policy=app.approvalReady;app.approvalReady=null;app.approvalInFlight=true;
                try{startActivityForResult(KeyChain.createManageCredentialsIntent(policy),APPROVE);}catch(Exception e){app.approvalInFlight=false;app.showResult(KeyboundApp.error(e));}
            }else if(app.pickerReady!=null&&!app.pickerWaiting){String alias=app.pickerReady;app.pickerReady=null;launchPicker(alias);}
        }
    }
    private void renderDialogs(){
        if(resultDialog!=null&&displayedResult!=app.result){resultDialog.dismiss();resultDialog=null;displayedResult=null;}
        if(importDialog!=null&&displayedImport!=app.importReview){importDialog.dismiss();importDialog=null;displayedImport=null;}
        if(!hasWindowFocus()||app.isBusy()||isFinishing()||isDestroyed())return;
        if(app.result!=null&&resultDialog==null){
            KeyboundApp.Result result=app.result;displayedResult=result;
            AlertDialog.Builder dialog=new AlertDialog.Builder(this).setTitle(result.exportKind==null?"Keybound result":result.exportKind.equals("certificate")?"Certificate ready":"CSR ready").setMessage(result.message);
            if(result.exportKind==null)dialog.setPositiveButton("OK",(d,w)->app.clearResult(result));
            else dialog.setPositiveButton(result.exportKind.equals("certificate")?"Export certificate":"Export CSR",(d,w)->{
                app.clearResult(result);try{export(result.alias,result.exportKind);}catch(Exception e){app.showResult(KeyboundApp.error(e));}
            }).setNegativeButton("Later",(d,w)->app.clearResult(result));
            dialog.setOnCancelListener(d->app.clearResult(result));resultDialog=dialog.create();resultDialog.show();
        }else if(app.importReview!=null&&importDialog==null&&app.result==null){
            KeyboundApp.ImportReview review=app.importReview;displayedImport=review;
            Runnable cancel=()->{if(app.importReview==review){app.importReview=null;app.notifyUi();}};
            importDialog=new AlertDialog.Builder(this).setTitle("Import into selected identity").setMessage(review.preview)
                .setNegativeButton("Cancel",(d,w)->cancel.run()).setOnCancelListener(d->cancel.run())
                .setPositiveButton("Import",(d,w)->{cancel.run();IdentityStore store=app.catalog.store(review.alias);app.runWithDialog("Installing certificate…",()->store.install(review.bytes));}).create();
            importDialog.show();
        }
    }
    private void showSubjectDialog(IdentityRow row){
        if(getFragmentManager().findFragmentByTag("subject")!=null)return;
        Bundle args=new Bundle();if(row!=null){args.putString("alias",row.alias);args.putString("name",row.name);args.putBoolean("installed",row.installed);
            android.content.SharedPreferences prefs=app.catalog.store(row.alias).prefs;
            args.putInt("self_signed_draft_days",prefs.getInt("self_signed_draft_days",0));
            CsrSubject subject=CsrSettings.read(prefs);for(String key:CsrSubject.KEYS)args.putString(key,subject.get(key));}
        SubjectDialog dialog=new SubjectDialog();dialog.setArguments(args);dialog.show(getFragmentManager(),"subject");
    }
    public static final class SubjectDialog extends DialogFragment {
        private EditText name,challenge,authSeconds,validDays;private TextView preview;
        private LinearLayout[] pages;
        private RadioGroup type;
        private ScrollView scroll;
        private int step;
        private boolean fresh;
        private final Map<String,LinearLayout> optionalFields=new LinkedHashMap<>();
        private static final String[] FIELD_TYPES={"Main name (CN)","Organizational unit (OU)","Organization (O)","Country (C)","State (ST)","City (L)","DNS name","Email"};
        private LinearLayout addSan,sanBranch,rootAdd;
        private static final String[] FIELD_HELP={
            "The main name attached to this identity. Keybound requires it for a client certificate.",
            "An optional Organizational Unit. Your CA may use it for a team or a device description.",
            "The organization associated with this identity. Include it only if your CA expects it.",
            "A two-letter country code, such as US. This is an optional subject attribute.",
            "The state, province, or region associated with this identity.",
            "The city or locality associated with this identity.",
            "DNS hostnames for this identity, not URLs or IP addresses. Separate multiple names with commas.",
            "Email addresses for this identity. Separate multiple addresses with commas."
        };
        private EnrollmentKey enrollmentKey;
        private CheckBox unlocked,recentAuth,rawRsa;private Spinner authMethod;
        private LinearLayout authOptions;
        private final Map<String,EditText> fields=new LinkedHashMap<>();
        private CsrSubject subject(){Map<String,String> values=new LinkedHashMap<>();for(String key:CsrSubject.KEYS)values.put(key,fields.get(key).getText().toString());return new CsrSubject(values);}
        private void updatePreview(){try{preview.setText("Requested certificate\n"+subject().preview());preview.setTextColor(TEXT);}catch(IllegalArgumentException e){preview.setText(e.getMessage());preview.setTextColor(0xffffb6a6);}}
        private static void withInfo(MainActivity activity,LinearLayout parent,View control,String title,String explanation){
            LinearLayout row=new LinearLayout(activity);row.setGravity(Gravity.CENTER_VERTICAL);
            row.addView(control,new LinearLayout.LayoutParams(0,LinearLayout.LayoutParams.WRAP_CONTENT,1));
            ImageButton info=new ImageButton(activity);
            info.setImageResource(android.R.drawable.ic_menu_info_details);
            info.setImageTintList(android.content.res.ColorStateList.valueOf(RAIL));
            android.util.TypedValue background=new android.util.TypedValue();
            if(activity.getTheme().resolveAttribute(android.R.attr.selectableItemBackgroundBorderless,background,true)){
                info.setBackgroundResource(background.resourceId);
            }
            info.setContentDescription("About "+title);
            info.setTooltipText("About "+title);
            info.setOnClickListener(v->new AlertDialog.Builder(activity).setTitle(title).setMessage(explanation)
                .setPositiveButton("OK",null).show());
            row.addView(info,new LinearLayout.LayoutParams(activity.dp(48),activity.dp(48)));
            parent.addView(row);
        }
        private static LinearLayout panel(MainActivity activity,LinearLayout parent,int indent){
            LinearLayout view=new LinearLayout(activity);view.setOrientation(LinearLayout.VERTICAL);
            view.setPadding(activity.dp(indent),0,0,0);parent.addView(view,new LinearLayout.LayoutParams(-1,-2));return view;
        }
        private boolean selfSigned(){return type.getCheckedRadioButtonId()==362;}
        private void showOptional(String key){
            LinearLayout row=optionalFields.get(key);
            if(row!=null){
                row.setVisibility(View.VISIBLE);updateAddButtons();
            }
        }
        private boolean hasAvailableField(int first,int end){
            for(int i=first;i<end;i++)
                if(optionalFields.get(CsrSubject.KEYS[i]).getVisibility()!=View.VISIBLE)return true;
            return false;
        }
        private void updateAddButtons(){
            sanBranch.setVisibility(hasAvailableField(6,8)&&
                optionalFields.get("dns").getVisibility()!=View.VISIBLE&&
                optionalFields.get("email").getVisibility()!=View.VISIBLE?View.GONE:View.VISIBLE);
            addSan.setVisibility(hasAvailableField(6,8)?View.VISIBLE:View.GONE);
            rootAdd.setVisibility(hasAvailableField(0,8)?View.VISIBLE:View.GONE);
        }
        private static final int BRASS=0xffe5cda0, RAIL=0xff94754e, DIALOG_INK=0xff20191b;
        private android.widget.PopupWindow openChoices;
        private record FieldChoice(String label,Runnable action){}
        private static LinearLayout rail(MainActivity activity,LinearLayout parent){
            LinearLayout view=new LinearLayout(activity){
                private final android.graphics.Paint wire=new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
                @Override protected void dispatchDraw(android.graphics.Canvas canvas){
                    super.dispatchDraw(canvas);
                    int last=-1;
                    wire.setColor(RAIL);wire.setStrokeWidth(activity.dp(1));
                    for(int i=0;i<getChildCount();i++){
                        View child=getChildAt(i);
                        if(child.getVisibility()!=View.VISIBLE||child.getHeight()==0)continue;
                        int joint=child.getTop()+Math.min(child.getHeight()/2,activity.dp(24));
                        canvas.drawLine(activity.dp(5),joint,activity.dp(14),joint,wire);
                        last=joint;
                    }
                    if(last>=0)canvas.drawLine(activity.dp(5),0,activity.dp(5),last,wire);
                }
            };
            view.setOrientation(LinearLayout.VERTICAL);
            view.setPadding(activity.dp(16),0,0,0);
            parent.addView(view,new LinearLayout.LayoutParams(-1,-2));return view;
        }
        private enum KeyStyle { ADD, PICK, REMOVE }
        private static void workbenchKey(MainActivity activity,Button button,String text,KeyStyle style){
            boolean remove=style==KeyStyle.REMOVE, add=style==KeyStyle.ADD;
            int[] tones=add?new int[]{0xff4d252d,0xff30191f}:new int[]{0xff342a2c,0xff2c2326};
            android.graphics.drawable.GradientDrawable key=new android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,tones);
            key.setCornerRadius(activity.dp(6));
            key.setStroke(activity.dp(1),add?0xff8e6548:0xff67534c);
            var ripple=new android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(0x40dcc393),key,null);
            button.setBackground(remove?new android.graphics.drawable.InsetDrawable(ripple,activity.dp(10)):ripple);
            button.setText(text);button.setAllCaps(false);button.setTextColor(add?BRASS:0xffdfcfb8);button.setTextSize(remove?17:14);
            if(add)button.setTypeface(Typeface.create(Typeface.MONOSPACE,Typeface.NORMAL));
            button.setMinWidth(0);button.setMinHeight(0);button.setMinimumWidth(0);button.setMinimumHeight(0);
            button.setGravity(remove?Gravity.CENTER:Gravity.START|Gravity.CENTER_VERTICAL);
            button.setPadding(remove?0:activity.dp(12),0,remove?0:activity.dp(10),0);
        }
        private static void addRemoveTarget(MainActivity activity,LinearLayout parent,Button button){
            LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(activity.dp(48),activity.dp(48));
            p.setMarginEnd(activity.dp(3));parent.addView(button,p);
        }
        private LinearLayout addRow(MainActivity activity,LinearLayout parent,String label,int first,int end){
            return actionRow(activity,parent,label,()->{
                List<FieldChoice> choices=new ArrayList<>();
                for(int i=first;i<end;i++){
                    final String key=CsrSubject.KEYS[i];
                    if(optionalFields.get(key).getVisibility()!=View.VISIBLE)
                        choices.add(new FieldChoice(FIELD_TYPES[i],()->{
                            showOptional(key);
                            fields.get(key).requestFocus();
                        }));
                }
                return choices;
            });
        }
        private LinearLayout actionRow(MainActivity activity,LinearLayout parent,String label,
                                       java.util.function.Supplier<List<FieldChoice>> getChoices){
            LinearLayout entry=panel(activity,parent,0);
            Button add=new Button(activity);workbenchKey(activity,add,"+",KeyStyle.ADD);
            add.setGravity(Gravity.CENTER);add.setPadding(0,0,0,0);add.setTextSize(20);
            add.setBackground(new android.graphics.drawable.InsetDrawable(add.getBackground(),activity.dp(10)));
            add.setContentDescription(label);add.setTooltipText(label);
            entry.addView(add,new LinearLayout.LayoutParams(activity.dp(48),activity.dp(48)));
            add.setOnClickListener(v->{
                closeChoices();
                var choices=getChoices.get();
                if(choices.isEmpty())return;
                ScrollView surface=new ScrollView(activity);
                final int rim=activity.dp(4);
                surface.setPadding(rim,rim,rim,rim);
                surface.setBackground(new android.graphics.drawable.Drawable(){
                    private final android.graphics.Paint paint=new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
                    @Override public void draw(android.graphics.Canvas c){
                        var b=getBounds();float r=activity.dp(5);
                        paint.setColor(0xff1e151b);c.drawRoundRect(b.left,b.top,b.right,b.bottom,r,r,paint);
                        int[] glass={0xff744157,0xffd6943e,0xff874535,0xffa15d67,0xff593447};
                        int pane=activity.dp(17), lead=Math.max(1,activity.dp(1));
                        c.save();var clip=new android.graphics.Path();
                        clip.addRoundRect(new android.graphics.RectF(b),r,r,android.graphics.Path.Direction.CW);c.clipPath(clip);
                        for(int x=b.left,i=0;x<b.right;x+=pane,i++){
                            paint.setColor(glass[i%glass.length]);
                            c.drawRect(x,b.top,Math.min(x+pane-lead,b.right),b.top+rim,paint);
                            c.drawRect(x,b.bottom-rim,Math.min(x+pane-lead,b.right),b.bottom,paint);
                        }
                        for(int y=b.top+rim,i=1;y<b.bottom-rim;y+=pane,i++){
                            paint.setColor(glass[i%glass.length]);
                            c.drawRect(b.left,y,b.left+rim,Math.min(y+pane-lead,b.bottom-rim),paint);
                            c.drawRect(b.right-rim,y,b.right,Math.min(y+pane-lead,b.bottom-rim),paint);
                        }
                        c.restore();
                    }
                    @Override public void setAlpha(int a){}
                    @Override public void setColorFilter(android.graphics.ColorFilter f){}
                    @Override public int getOpacity(){return android.graphics.PixelFormat.TRANSLUCENT;}
                });
                LinearLayout options=new LinearLayout(activity);options.setOrientation(LinearLayout.VERTICAL);
                options.setBackgroundColor(0xff2c2326);surface.addView(options);
                for(var choice:choices){
                    Button pick=new Button(activity);workbenchKey(activity,pick,choice.label(),KeyStyle.PICK);
                    pick.setContentDescription(choice.label());options.addView(pick,new LinearLayout.LayoutParams(-1,activity.dp(48)));
                    pick.setOnClickListener(w->{closeChoices();choice.action().run();});
                }
                android.graphics.Rect available=new android.graphics.Rect();add.getWindowVisibleDisplayFrame(available);
                int w=Math.min(activity.dp(260),Math.max(activity.dp(120),available.width()-activity.dp(24)));
                android.widget.PopupWindow popup=new android.widget.PopupWindow(surface,w,-2,true);
                popup.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT));
                popup.setOutsideTouchable(true);popup.setElevation(activity.dp(10));
                popup.setInputMethodMode(android.widget.PopupWindow.INPUT_METHOD_NOT_NEEDED);
                int max=popup.getMaxAvailableHeight(add,0,true);
                popup.setHeight(Math.min(choices.size()*activity.dp(48)+2*rim,Math.max(activity.dp(48),max)));
                openChoices=popup;
                popup.setOnDismissListener(()->{if(openChoices==popup)openChoices=null;});
                popup.showAsDropDown(add,0,0,Gravity.START);
            });
            return entry;
        }
        private void closeChoices(){
            if(openChoices!=null){
                var popup=openChoices;openChoices=null;popup.dismiss();
            }
        }
        @Override public void onStop(){closeChoices();super.onStop();}
        private LinearLayout branchHeader(MainActivity activity,LinearLayout parent,String title,String help,Runnable remove){
            LinearLayout line=new LinearLayout(activity);line.setGravity(Gravity.CENTER_VERTICAL);parent.addView(line);
            Button x=new Button(activity);workbenchKey(activity,x,"×",KeyStyle.REMOVE);x.setContentDescription("Remove "+title);
            addRemoveTarget(activity,line,x);
            x.setOnClickListener(v->{closeChoices();remove.run();});
            LinearLayout main=new LinearLayout(activity);main.setOrientation(LinearLayout.VERTICAL);
            line.addView(main,new LinearLayout.LayoutParams(0,-2,1));
            TextView heading=activity.text(title,17,BRASS);
            heading.setTypeface(Typeface.create("serif",Typeface.BOLD));
            withInfo(activity,main,heading,title,help);
            return rail(activity,parent);
        }
        private void clearSan(){
            for(String key:new String[]{"dns","email"}){
                fields.get(key).setText("");
                optionalFields.get(key).setVisibility(View.GONE);
            }
            sanBranch.setVisibility(View.GONE);
        }
        private static void structureNode(MainActivity activity,LinearLayout parent,CertificateStructure.Node node){
            final String value=node.value();
            String title=node.name()+" · "+(value.isEmpty()?"Read-only":value);
            if(node.children().isEmpty()){
                withInfo(activity,parent,activity.text(title,14,TEXT),node.name(),node.help());
                return;
            }
            Button toggle=new Button(activity);toggle.setAllCaps(false);toggle.setText("▸ "+title);
            withInfo(activity,parent,toggle,node.name(),node.help());
            LinearLayout children=panel(activity,parent,12);
            children.setVisibility(View.GONE);
            for(CertificateStructure.Node child:node.children())structureNode(activity,children,child);
            toggle.setOnClickListener(v->{
                boolean open=children.getVisibility()!=View.VISIBLE;
                children.setVisibility(open?View.VISIBLE:View.GONE);
                toggle.setText((open?"▾ ":"▸ ")+title);
            });
        }
        @Override public Dialog onCreateDialog(Bundle saved){
            MainActivity activity=(MainActivity)getActivity();fresh=getArguments().getString("alias")==null;
            step=saved==null?0:saved.getInt("wizard_step",0);
            LinearLayout content=new LinearLayout(activity);content.setOrientation(LinearLayout.VERTICAL);
            content.setPadding(activity.dp(22),activity.dp(10),activity.dp(22),activity.dp(12));
            pages=new LinearLayout[fresh?3:2];for(int i=0;i<pages.length;i++)pages[i]=panel(activity,content,0);
            pages[pages.length-1].addView(activity.text("Choose how this client certificate will be issued.",15,MUTED));
            type=new RadioGroup(activity);
            RadioButton ca=new RadioButton(activity);ca.setId(361);ca.setText("Request from a certificate authority (CSR)");type.addView(ca);
            RadioButton self=new RadioButton(activity);self.setId(362);self.setText("Self-sign on this device");type.addView(self);
            pages[pages.length-1].addView(type);
            LinearLayout selfOptions=panel(activity,pages[pages.length-1],18);
            selfOptions.addView(activity.text("No CA is involved. The issuer is the subject you entered. Configure your server to trust this certificate explicitly.",14,MUTED));
            int suggested=getArguments().getInt("self_signed_draft_days",0);
            validDays=activity.input(selfOptions,"Expires after (days)",saved==null?Integer.toString(suggested>0?suggested:365):saved.getString("valid_days","365"),363);
            validDays.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
            type.setOnCheckedChangeListener((v,i)->{selfOptions.setVisibility(i==362?View.VISIBLE:View.GONE);if(isResumed()&&getDialog()!=null)showStep();});
            type.check((saved==null?suggested>0:saved.getBoolean("wizard_self"))?362:361);
            selfOptions.setVisibility(selfSigned()?View.VISIBLE:View.GONE);
            LinearLayout form=pages[0];
            LinearLayout record=panel(activity,form,0);
            android.graphics.drawable.GradientDrawable paper=new android.graphics.drawable.GradientDrawable();
            paper.setColor(0xff251e20);paper.setCornerRadius(activity.dp(10));paper.setStroke(activity.dp(1),RAIL);
            record.setBackground(paper);record.setPadding(activity.dp(9),activity.dp(8),activity.dp(9),activity.dp(8));
            TextView folio=activity.text("Certificate workbench",21,BRASS);
            folio.setTypeface(Typeface.create("serif",Typeface.BOLD));folio.setGravity(Gravity.CENTER);
            folio.setPadding(activity.dp(8),activity.dp(9),activity.dp(8),activity.dp(7));
            android.graphics.drawable.GradientDrawable cap=new android.graphics.drawable.GradientDrawable();
            float apex=activity.dp(30), foot=activity.dp(4);
            cap.setColor(0xff48252d);cap.setStroke(activity.dp(1),RAIL);
            cap.setCornerRadii(new float[]{apex,apex,apex,apex,foot,foot,foot,foot});
            LinearLayout crown=new LinearLayout(activity);crown.setOrientation(LinearLayout.VERTICAL);
            crown.setBackground(cap);record.addView(crown,new LinearLayout.LayoutParams(-1,-2));
            View crest=new View(activity){
                private final android.graphics.Paint paint=new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
                @Override protected void onDraw(android.graphics.Canvas c){
                    float x=getWidth()/2f,y=getHeight()/2f+activity.dp(3),u=activity.dp(1);
                    paint.setColor(0xffb28b54);paint.setStrokeWidth(2*u);
                    for(int side:new int[]{-1,1}){
                        float a=x+side*21*u,b=x+side*49*u,d=x+side*91*u;
                        c.drawLine(a,y-8*u,b,y-8*u,paint);c.drawLine(b,y-8*u,b+side*10*u,y,paint);
                        c.drawLine(b+side*10*u,y,d,y,paint);c.drawCircle(d,y,3*u,paint);
                        c.drawLine(a,y+8*u,d-side*9*u,y+8*u,paint);
                    }
                    var wheel=new android.graphics.Path();
                    for(int i=0;i<48;i++){
                        double angle=i*Math.PI/24;float r=(i%4==0||i%4==3?20:23)*u;
                        float a=x+(float)Math.cos(angle)*r,b=y+(float)Math.sin(angle)*r;
                        if(i==0)wheel.moveTo(a,b);else wheel.lineTo(a,b);
                    }
                    wheel.close();paint.setColor(0xffa48854);c.drawPath(wheel,paint);
                    paint.setColor(0xff50282c);c.drawCircle(x,y,17*u,paint);
                    paint.setColor(BRASS);
                    c.save();c.rotate(45,x,y-5*u);paint.setStyle(android.graphics.Paint.Style.STROKE);
                    paint.setStrokeWidth(u);c.drawRect(x-3*u,y-8*u,x+3*u,y-2*u,paint);c.restore();
                    paint.setStyle(android.graphics.Paint.Style.FILL);
                    c.drawLine(x,y-1*u,x,y+10*u,paint);c.drawLine(x,y+8*u,x+5*u,y+8*u,paint);
                }
            };
            crest.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            crown.addView(crest,new LinearLayout.LayoutParams(-1,activity.dp(50)));
            folio.setPadding(activity.dp(8),0,activity.dp(8),activity.dp(8));
            crown.addView(folio,new LinearLayout.LayoutParams(-1,-2));
            LinearLayout subjectInputs=panel(activity,record,0);
            sanBranch=new LinearLayout(activity);sanBranch.setOrientation(LinearLayout.VERTICAL);
            LinearLayout sanInputs=branchHeader(activity,sanBranch,"Alternative names (SAN)",
                "Additional names or email addresses associated with this identity.",()->{clearSan();updateAddButtons();});
            String[] labels=FIELD_TYPES;
            String[] hints={"Required","Team or device","Organization","Two-letter country code","State or region","City","host.example.com","name@example.com"};
            for(int i=0;i<labels.length;i++){
                String key=CsrSubject.KEYS[i];
                LinearLayout parent=i>=6?sanInputs:subjectInputs;
                LinearLayout row=panel(activity,parent,0);
                LinearLayout inputParent=row;
                {
                    LinearLayout line=new LinearLayout(activity);line.setGravity(Gravity.CENTER_VERTICAL);
                    row.addView(line,new LinearLayout.LayoutParams(-1,-2));
                    inputParent=new LinearLayout(activity);inputParent.setOrientation(LinearLayout.VERTICAL);
                    Button remove=new Button(activity);workbenchKey(activity,remove,"×",KeyStyle.REMOVE);
                    String action="Remove "+labels[i];remove.setContentDescription(action);remove.setTooltipText(action);
                    addRemoveTarget(activity,line,remove);
                    line.addView(inputParent,new LinearLayout.LayoutParams(0,-2,1));
                    optionalFields.put(key,row);
                    remove.setOnClickListener(v->{
                        closeChoices();fields.get(key).setText("");
                        row.setVisibility(View.GONE);updateAddButtons();
                    });
                }
                LinearLayout fieldGroup=new LinearLayout(activity);fieldGroup.setOrientation(LinearLayout.VERTICAL);
                withInfo(activity,inputParent,fieldGroup,labels[i],FIELD_HELP[i]);
                EditText field=activity.input(fieldGroup,labels[i],saved==null?getArguments().getString(key,""):saved.getString(key,""),320+i);
                field.setBackgroundTintList(new android.content.res.ColorStateList(
                    new int[][]{new int[]{android.R.attr.state_focused},new int[]{}},new int[]{BRASS,RAIL}));
                field.setHint(hints[i]);field.setContentDescription(labels[i]);fields.put(key,field);
                {
                    boolean show=saved!=null?saved.getBoolean("show_"+key,i==0):i==0||!field.getText().toString().isEmpty();
                    row.setVisibility(show?View.VISIBLE:View.GONE);
                }
            }
            record.addView(sanBranch,new LinearLayout.LayoutParams(-1,-2));
            addSan=addRow(activity,sanInputs,"Add alternative name",6,8);
            rootAdd=addRow(activity,record,"Add certificate field",0,8);
            updateAddButtons();
            if(fresh)name=activity.input(form,"Label in Keybound (optional)",saved==null?"":saved.getString("name",""),301);
            for(String key:new String[]{"cn","email","o","c","st","l"}){
                LinkedHashSet<String> suggestions=new LinkedHashSet<>();
                for(String alias:activity.app.catalog.aliases()){
                    String value=activity.app.catalog.store(alias).prefs.getString(key.equals("cn")?"cn":"csr_"+key,"");if(!value.isEmpty())suggestions.add(value);
                }
                if(key.equals("c")){String country=activity.getResources().getConfiguration().getLocales().get(0).getCountry();if(country.matches("[A-Z]{2}"))suggestions.add(country);}
                AutoCompleteTextView field=(AutoCompleteTextView)fields.get(key);field.setThreshold(1);
                field.setAdapter(new ArrayAdapter<String>(activity,android.R.layout.simple_dropdown_item_1line,new ArrayList<>(suggestions)));
                field.setOnClickListener(v->{if(!suggestions.isEmpty())field.showDropDown();});
            }
            Button account=new Button(activity);account.setText("Suggest from an Android account…");account.setAllCaps(false);
            withInfo(activity,form,account,"Account suggestions","Tap Main name or Email for values from saved identities, or choose an Android account. Country suggestions use your device locale.");
            account.setOnClickListener(v->{try{startActivityForResult(android.accounts.AccountManager.newChooseAccountIntent(null,null,null,"Choose an account to suggest CSR username/email",null,null,null),401);}catch(Exception e){new AlertDialog.Builder(activity).setMessage("Account chooser unavailable: "+KeyboundApp.error(e)).setPositiveButton("OK",null).show();}});
            preview=activity.text("",14,TEXT);preview.setTextIsSelectable(true);
            withInfo(activity,pages[pages.length-1],preview,"Certificate fields","CN is the main name. OU can describe a team or device. Enter actual DNS names in the DNS field, not the device name. SAN fields accept comma-separated values. The CA decides which requested fields appear in the issued certificate.");
            android.text.TextWatcher watcher=new android.text.TextWatcher(){public void beforeTextChanged(CharSequence s,int start,int count,int after){}public void onTextChanged(CharSequence s,int start,int before,int count){updatePreview();}public void afterTextChanged(android.text.Editable s){}};
            for(EditText field:fields.values())field.addTextChangedListener(watcher);updatePreview();
            if(fresh){
                LinearLayout keyForm=pages[1];
                withInfo(activity,keyForm,activity.text("Key type",18,TEXT),"Key type",
                    "StrongBox keeps the key in dedicated security hardware. TEE isolates it on the main processor. Both keep the key non-exportable; Keybound checks the backing and does not fall back.\n\nML-DSA is a post-quantum signing algorithm. Device key support is separate from a client app’s TLS support.");
                EnrollmentKey restored=EnrollmentKey.fromId(saved==null?null:saved.getString("enrollment_key"));
                List<EnrollmentKey> verified=EnrollmentKey.available(activity.app.deviceSupport.report());
                if(restored!=null)enrollmentKey=restored;
                else if(verified.stream().anyMatch(key->key.id.equals(EnrollmentKey.DEFAULT.id)))
                    enrollmentKey=EnrollmentKey.DEFAULT;
                else if(verified.isEmpty())
                    enrollmentKey=activity.getPackageManager().hasSystemFeature(android.content.pm.PackageManager.FEATURE_STRONGBOX_KEYSTORE)
                        ?EnrollmentKey.DEFAULT:EnrollmentKey.fromId("rsa-2048-tee");
                else enrollmentKey=verified.get(0);
                Button chooseKey=new Button(activity);
                chooseKey.setAllCaps(false);
                chooseKey.setText(enrollmentKey.label+"  ▾");
                keyForm.addView(chooseKey,new LinearLayout.LayoutParams(-1,-2));
                keyForm.addView(activity.text(KeyUse.P256_WARNING,14,0xffffb6a6));
                LinearLayout rsaOptions=new LinearLayout(activity);rsaOptions.setOrientation(LinearLayout.VERTICAL);keyForm.addView(rsaOptions);
                rawRsa=new CheckBox(activity);rawRsa.setText("Try Conscrypt TLS 1.3 compatibility");rawRsa.setTextColor(TEXT);
                rawRsa.setChecked(saved!=null&&saved.getBoolean("rsa_raw_compat",false));
                withInfo(activity,rsaOptions,rawRsa,"Conscrypt TLS 1.3 compatibility",
                    "Lets Android’s TLS library format RSA-PSS and use StrongBox for the private-key operation. An app you grant access to can use raw RSA with this non-exportable key. This option is for client authentication, not encryption.");
                rsaOptions.setVisibility(enrollmentKey.supportsRawRsa?View.VISIBLE:View.GONE);
                chooseKey.setOnClickListener(v->EnrollmentKeyPicker.show(activity,activity.app.deviceSupport,enrollmentKey,key->{
                    enrollmentKey=key;
                    chooseKey.setText(key.label+"  ▾");
                    rsaOptions.setVisibility(key.supportsRawRsa?View.VISIBLE:View.GONE);
                    if(!key.supportsRawRsa)rawRsa.setChecked(false);
                }));
                withInfo(activity,keyForm,activity.text("Key use",18,TEXT),"Key use",
                    "Both options are off by default. You can combine them, but changing either after creation requires a new key and certificate.");
                unlocked=new CheckBox(activity);unlocked.setText("Require the phone to be unlocked");unlocked.setTextColor(TEXT);
                boolean unlockSupported=Build.VERSION.SDK_INT>=35;unlocked.setEnabled(unlockSupported);
                unlocked.setChecked(unlockSupported&&saved!=null&&saved.getBoolean("use_unlocked",false));
                withInfo(activity,keyForm,unlocked,"Require the phone to be unlocked",unlockSupported
                    ?"Blocks signing while locked. Leave off for background mail sync while locked."
                    :"Available on Android 15 and later.");
                recentAuth=new CheckBox(activity);recentAuth.setText("Require recent authentication");recentAuth.setTextColor(TEXT);
                recentAuth.setChecked(saved!=null&&saved.getBoolean("use_recent_auth",false));
                withInfo(activity,keyForm,recentAuth,"Require recent authentication",
                    "Signing stops when the timer expires, even if the phone stays unlocked. Unlock with an accepted method or use Authenticate for this key.");
                authOptions=new LinearLayout(activity);authOptions.setOrientation(LinearLayout.VERTICAL);keyForm.addView(authOptions);
                authSeconds=activity.input(authOptions,"Authentication window in seconds",saved==null?"300":saved.getString("use_auth_seconds","300"),304);
                authSeconds.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
                authOptions.addView(activity.text("Accepted authentication",13,MUTED));
                authMethod=new Spinner(activity);authMethod.setContentDescription("Accepted authentication");
                ArrayAdapter<String> methods=new ArrayAdapter<>(activity,android.R.layout.simple_spinner_item,new String[]{KeyUse.methodLabel(KeyUse.EITHER),KeyUse.methodLabel(KeyUse.PIN),KeyUse.methodLabel(KeyUse.BIOMETRIC)});
                methods.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);authMethod.setAdapter(methods);
                authMethod.setSelection(saved==null?0:saved.getInt("use_auth_index",0));authOptions.addView(authMethod);
                authOptions.setVisibility(recentAuth.isChecked()?View.VISIBLE:View.GONE);
                recentAuth.setOnCheckedChangeListener((v,checked)->authOptions.setVisibility(checked?View.VISIBLE:View.GONE));
                challenge=activity.input(keyForm,"CA attestation challenge (optional hex)",saved==null?"":saved.getString("challenge",""),303);challenge.setHint("Blank = random challenge");
            }
            scroll=new ScrollView(activity);scroll.addView(content);
            return new AlertDialog.Builder(activity).setTitle("Certificate wizard").setView(scroll)
                .setNegativeButton("Cancel",null).setNeutralButton("Back",null).setPositiveButton("Next",null).create();
        }
        private int days(){
            if(!selfSigned())return 0;
            int days;
            try{days=Integer.parseInt(validDays.getText().toString().trim());}catch(NumberFormatException e){days=0;}
            if(days<1||days>3650){validDays.setError("Enter 1 to 3650 days.");validDays.requestFocus();throw new IllegalArgumentException("Enter a validity from 1 to 3650 days.");}
            return days;
        }
        private void showStep(){
            AlertDialog dialog=(AlertDialog)getDialog();
            closeChoices();
            for(int i=0;i<pages.length;i++)pages[i].setVisibility(i==step?View.VISIBLE:View.GONE);
            String[] labels=fresh?new String[]{"Certificate fields","Hardware key","Review"}:
                new String[]{"Certificate fields","Review"};
            dialog.setTitle((step+1)+" of "+pages.length+(step==0?"":" · "+labels[step]));
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setVisibility(step==0?View.INVISIBLE:View.VISIBLE);
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setText(step<pages.length-1?"Next":selfSigned()?"Create certificate":"Create CSR");
            if(step==pages.length-1){
                updatePreview();
                preview.append(fresh?"\n\nKey: "+enrollmentKey.label:"\n\nUses this identity’s existing key.");
                if(selfSigned()){
                    preview.append("\n\nYour server must trust this self-signed certificate explicitly.");
                    if(getArguments().getBoolean("installed"))preview.append("\nThis replaces the currently installed certificate, not the key.");
                }else preview.append("\n\nNext: export and send the request to your CA, mark it sent, then import the certificate it issues.");
            }
            scroll.scrollTo(0,0);
        }
        @Override public void onStart(){
            super.onStart();AlertDialog dialog=(AlertDialog)getDialog();
            if(dialog.getWindow()!=null){
                var backdrop=new android.graphics.drawable.GradientDrawable();
                backdrop.setCornerRadius(getResources().getDisplayMetrics().density*12);
                backdrop.setColor(DIALOG_INK);
                backdrop.setStroke(Math.max(1,(int)getResources().getDisplayMetrics().density),0xff57443d);
                dialog.getWindow().setBackgroundDrawable(backdrop);
            }
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setTextColor(BRASS);
            dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setTextColor(0xffc9b38b);
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setTextColor(0xffc9b38b);
            showStep();
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v->{if(step>0){step--;showStep();}});
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
                CsrSubject subject;try{subject=subject();}catch(IllegalArgumentException e){updatePreview();new AlertDialog.Builder(getActivity()).setTitle("Check certificate fields").setMessage(e.getMessage()).setPositiveButton("OK",null).show();return;}
                if(step<pages.length-1){step++;showStep();return;}
                int validity;try{validity=days();}catch(IllegalArgumentException ignored){return;}
                MainActivity activity=(MainActivity)getActivity();KeyboundApp app=activity.app;if(activity.occupied()){preview.setText("Wait for the current operation to finish.");return;}
                String alias=getArguments().getString("alias");
                if(alias==null){
                    String label=name.getText().toString().trim(),ch=challenge.getText().toString().trim();
                    final EnrollmentKey key=enrollmentKey;
                    KeyUse use;
                    try{
                        int seconds=recentAuth.isChecked()?Integer.parseInt(authSeconds.getText().toString().trim()):0;
                        if(recentAuth.isChecked()&&seconds<1)throw new IllegalArgumentException();
                        int method=new int[]{KeyUse.EITHER,KeyUse.PIN,KeyUse.BIOMETRIC}[authMethod.getSelectedItemPosition()];
                        use=new KeyUse(unlocked.isChecked(),seconds,method);
                    }catch(IllegalArgumentException ex){
                        authSeconds.setError("Enter 1 to 86400 seconds.");authSeconds.requestFocus();return;
                    }
                    boolean raw=key.supportsRawRsa&&rawRsa.isChecked();
                    app.run("Preparing new identity…",()->{
                        String newAlias=app.catalog.draft(label,subject,key,ch,use,raw,validity);
                        app.main.post(()->{app.selectedAlias=newAlias;app.requestApproval(newAlias);});return "Preparing Android approval for the new identity.";
                    });
                }else{IdentityStore store=app.catalog.store(alias);
                    if(validity>0)app.runForExport("Creating self-signed certificate…",alias,"certificate",()->store.selfSign(subject,validity));
                    else app.runForExport("Creating CSR for CN="+subject.cn()+"…",alias,"csr",()->store.createCsr(subject));}
                dismiss();
            });
        }
        @Override public void onActivityResult(int request,int result,Intent data){
            super.onActivityResult(request,result,data);
            if(request!=401||result!=Activity.RESULT_OK||data==null)return;
            String account=data.getStringExtra(android.accounts.AccountManager.KEY_ACCOUNT_NAME);if(account==null||account.trim().isEmpty())return;
            List<String> choices=new ArrayList<>();List<Runnable> actions=new ArrayList<>();
            try{CsrSubject.commonName(account);choices.add("Use account name as CN: "+account);actions.add(()->{showOptional("cn");fields.get("cn").setText(account);});}catch(IllegalArgumentException ignored){}
            int at=account.indexOf('@');
            if(at>0){String local=account.substring(0,at);try{CsrSubject.commonName(local);choices.add("Use local part as CN: "+local);actions.add(()->{showOptional("cn");fields.get("cn").setText(local);});}catch(IllegalArgumentException ignored){} }
            try{new CsrSubject(Map.of("cn","validation","email",account));choices.add("Use as email SAN: "+account);actions.add(()->{showOptional("email");fields.get("email").setText(account);});}catch(IllegalArgumentException ignored){}
            if(choices.isEmpty()){new AlertDialog.Builder(getActivity()).setMessage("This account name cannot be used as a CN or email SAN. Enter the server username manually.").setPositiveButton("OK",null).show();return;}
            new AlertDialog.Builder(getActivity()).setTitle("Account suggestions — choose the server identity").setItems(choices.toArray(new String[0]),(d,which)->actions.get(which).run()).setNegativeButton("Cancel",null).show();
        }
        @Override public void onSaveInstanceState(Bundle saved){
            super.onSaveInstanceState(saved);
            saved.putInt("wizard_step",step);saved.putBoolean("wizard_self",selfSigned());saved.putString("valid_days",validDays.getText().toString());
            for(String key:CsrSubject.KEYS)saved.putString(key,fields.get(key).getText().toString());
            for(Map.Entry<String,LinearLayout> field:optionalFields.entrySet())saved.putBoolean("show_"+field.getKey(),field.getValue().getVisibility()==View.VISIBLE);
            if(name!=null){saved.putString("name",name.getText().toString());saved.putString("challenge",challenge.getText().toString());saved.putString("enrollment_key",enrollmentKey.id);
                saved.putBoolean("rsa_raw_compat",rawRsa.isChecked());saved.putBoolean("use_unlocked",unlocked.isChecked());saved.putBoolean("use_recent_auth",recentAuth.isChecked());
                saved.putString("use_auth_seconds",authSeconds.getText().toString());saved.putInt("use_auth_index",authMethod.getSelectedItemPosition());}
        }
    }
    private void viewInstalledCertificate(){
        IdentityStore store=app.catalog.store(selectedAlias());
        app.run("Reading installed certificate…",()->{
            var certificates=Pki.certificates(store.certificateBytes());
            var actual=CertificateStructure.installed(certificates.get(0));
            app.main.post(()->{
                if(isFinishing()||isDestroyed())return;
                ScrollView scroll=new ScrollView(this);
                LinearLayout tree=new LinearLayout(this);tree.setOrientation(LinearLayout.VERTICAL);
                tree.setPadding(dp(16),0,dp(16),dp(16));scroll.addView(tree);
                for(var node:actual.children())SubjectDialog.structureNode(this,tree,node);
                new AlertDialog.Builder(this).setTitle(actual.name()).setView(scroll)
                    .setPositiveButton("Close",null).show();
            });
            return "Read the installed certificate.";
        });
    }
    private void export(String alias,String kind){
        IdentityFiles.validateAlias(alias);exportAlias=alias;exportKind=kind;
        startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
            .setType(kind.equals("bundle")?"application/zip":kind.equals("certificate")?"application/x-pem-file":"application/pkcs10")
            .putExtra(Intent.EXTRA_TITLE,kind.equals("bundle")?alias+"-enrollment.zip":kind.equals("certificate")?alias+".pem":alias+".csr"),EXPORT);
    }
    @Override protected void onActivityResult(int request,int result,Intent data){
        super.onActivityResult(request,result,data);
        if(request==APPROVE){app.finishApproval(result==RESULT_OK);return;}
        if(request==EXPORT_SUPPORT){
            final String json=pendingSupportExport;pendingSupportExport=null;
            if(result!=RESULT_OK||data==null||data.getData()==null||json==null)return;
            final Uri target=data.getData();
            app.runWithDialog("Saving device support JSON…",()->{
                try(OutputStream out=app.getContentResolver().openOutputStream(target,"wt")){
                    if(out==null)throw new IOException("Cannot open destination.");
                    out.write(json.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                }
                return "Device support JSON saved.";
            });
            return;
        }
        if(result!=RESULT_OK||data==null||data.getData()==null)return;
        Uri uri=data.getData();
        if(request==EXPORT){
            final String alias=exportAlias,kind=exportKind;IdentityStore store=app.catalog.store(alias);
            app.runWithDialog("Exporting public enrollment material…",()->{
                byte[] bytes=kind.equals("bundle")?store.enrollmentBundle():kind.equals("certificate")?store.certificateBytes():store.csrBytes();
                try(OutputStream out=app.getContentResolver().openOutputStream(uri,"wt")){if(out==null)throw new IOException("Cannot open destination.");out.write(bytes);}
                return "Export complete for "+store.prefs.getString("name",store.prefs.getString("cn",alias))+".\nNo private key was exported.";
            });
        }
        if(request==IMPORT){
            final String alias=importAlias;IdentityStore store=app.catalog.store(alias);
            app.run("Checking certificate for selected identity…",()->{
                byte[] bytes;try(InputStream in=app.getContentResolver().openInputStream(uri)){if(in==null)throw new IOException("Cannot open certificate.");bytes=Pki.readBounded(in,1024*1024);}
                String preview="Identity: "+store.prefs.getString("name",store.prefs.getString("cn",alias))+"\nAlias: "+alias+"\n\n"+store.preview(bytes);
                app.main.post(()->{app.importReview=new KeyboundApp.ImportReview(alias,preview,bytes);app.notifyUi();});return "Certificate validated. Review and confirm the import.";
            });
        }
    }
    private void deleteSelected(){
        IdentityRow row=selected();if(row==null)return;String alias=row.alias;
        new AlertDialog.Builder(this).setTitle("Delete "+row.name+"?")
            .setMessage(row.hasKey?"Permanently removes this identity’s hardware key and certificate. Exported bundles cannot restore the key.":"Remove this draft? Any existing key must be accessible before it can be deleted.")
            .setNegativeButton("Cancel",null).setPositiveButton("Delete",(d,w)->{
                IdentityStore store=app.catalog.store(alias);
                app.runWithDialog("Deleting selected identity…",()->{
                    if(!app.catalog.managed())throw new IllegalStateException("Restore Android approval before deleting an identity.");
                    if(store.exists())store.delete();
                    app.catalog.forget(alias);return "Deleted "+row.name+". Other identities are unchanged.";
                });
            }).show();
    }
    private void testPicker(){
        String alias=selectedAlias();IdentityStore store=app.catalog.store(alias);
        app.run("Preparing certificate picker…",()->{store.preparePicker();app.main.post(()->{app.pickerReady=alias;app.notifyUi();});return "Opening Android certificate picker…";});
    }
    private void launchPicker(String expectedAlias){
        final int request=++app.pickerRequest;app.pickerWaiting=true;app.pickerAlias=expectedAlias;app.pickerStarted=SystemClock.elapsedRealtime();app.notifyUi();
        try{
            KeyChain.choosePrivateKeyAlias(this,alias->app.main.post(()->{
                if(request!=app.pickerRequest||!app.pickerWaiting)return;app.pickerWaiting=false;
                if(alias==null)app.showResult("Android returned no certificate. Selection was canceled or no eligible identity was offered.");
                else{IdentityStore store=app.catalog.store(expectedAlias);app.runWithDialog("Testing selected identity…",()->store.verifyAlias(alias));}
            }),null,null,(String)null,-1,null);schedulePickerTimeout();
        }catch(Exception e){app.pickerWaiting=false;app.showResult("Could not open certificate picker: "+KeyboundApp.error(e));}
    }
    @Override public void onWindowFocusChanged(boolean focused){super.onWindowFocusChanged(focused);if(focused&&app!=null&&status!=null){render();schedulePickerTimeout();}}
    private void schedulePickerTimeout(){
        if(!app.pickerWaiting)return;final int request=app.pickerRequest;
        app.main.postDelayed(()->{if(isDestroyed()||isFinishing()||!hasWindowFocus()||!app.pickerWaiting||request!=app.pickerRequest)return;app.pickerWaiting=false;app.showResult("Android has not returned a certificate-picker result after 15 seconds. Retry and report your Android version if no picker appears.");},Math.max(500,15000-(SystemClock.elapsedRealtime()-app.pickerStarted)));
    }
    private LinearLayout card(LinearLayout parent){
        LinearLayout box=new LinearLayout(this);box.setOrientation(LinearLayout.VERTICAL);box.setPadding(dp(16),dp(16),dp(16),dp(16));GradientDrawable bg=new GradientDrawable();bg.setColor(CARD);bg.setCornerRadius(dp(16));box.setBackground(bg);
        LinearLayout.LayoutParams params=new LinearLayout.LayoutParams(-1,-2);params.topMargin=dp(16);parent.addView(box,params);return box;
    }
    private TextView text(String value,int size,int color){TextView label=new TextView(this);label.setText(value);label.setTextColor(color);label.setTextSize(size);label.setLineSpacing(dp(3),1f);return label;}
    private EditText input(LinearLayout parent,String label,String value,int id){
        TextView caption=text(label,14,MUTED);caption.setPadding(0,dp(12),0,dp(3));parent.addView(caption);EditText input=new AutoCompleteTextView(this);input.setId(id);input.setText(value);input.setTextColor(TEXT);input.setHintTextColor(MUTED);input.setTextSize(16);input.setSingleLine(true);
        input.setInputType(android.text.InputType.TYPE_CLASS_TEXT|android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);parent.addView(input,new LinearLayout.LayoutParams(-1,-2));return input;
    }
    private Button button(LinearLayout parent,String label,Runnable action){
        Button button=new Button(this);button.setText(label);button.setAllCaps(false);button.setTextColor(ACCENT);button.setTextSize(14);
        button.setOnClickListener(v->{try{action.run();}catch(Exception e){app.showResult(KeyboundApp.error(e));}});LinearLayout.LayoutParams params=new LinearLayout.LayoutParams(-1,-2);params.topMargin=dp(7);parent.addView(button,params);controls.add(button);return button;
    }
    private int dp(int value){return Math.round(value*getResources().getDisplayMetrics().density);}
}
