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
    private static final int APPROVE=10,EXPORT=11,IMPORT=12,EXPORT_SUPPORT=13;
    private static final int BG=0xff0c1420,CARD=0xff162231,TEXT=0xffedf4fa,MUTED=0xffa5b7c8,ACCENT=0xff65e3c1;
    private KeyboundApp app;
    private LinearLayout identities,detail;
    private TextView approvalState,detailTitle,detailState,detailInfo,detailWarning,status;
    private EditText url;
    private CheckBox tls13Only;
    private Button approve,add,create,csr,bundle,importCert,picker,probe,delete,authenticate;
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
        if(saved!=null){pendingSupportExport=saved.getString("pendingSupportExport");exportKind=saved.getString("exportKind","csr");exportAlias=saved.getString("exportAlias");importAlias=saved.getString("importAlias");app.selectedAlias=saved.getString("selectedAlias",app.selectedAlias);app.approvalInFlight=saved.getBoolean("approvalInFlight",app.approvalInFlight);}
        LinearLayout root=new LinearLayout(this);root.setOrientation(LinearLayout.VERTICAL);root.setBackgroundColor(BG);
        root.setOnApplyWindowInsetsListener((v,insets)->{android.graphics.Insets bars=insets.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout());v.setPadding(bars.left,bars.top,bars.right,bars.bottom);return insets;});
        ScrollView scroll=new ScrollView(this);scroll.setFillViewport(true);root.addView(scroll);
        LinearLayout content=new LinearLayout(this);content.setOrientation(LinearLayout.VERTICAL);content.setPadding(dp(20),dp(24),dp(20),dp(32));scroll.addView(content);
        LinearLayout heading=new LinearLayout(this);heading.setGravity(Gravity.CENTER_VERTICAL);content.addView(heading);
        TextView title=text("Keybound",36,TEXT);title.setTypeface(null,Typeface.BOLD);heading.addView(title,new LinearLayout.LayoutParams(0,-2,1));
        Button menu=new Button(this);menu.setText("☰");menu.setContentDescription("Menu");heading.addView(menu);
        menu.setOnClickListener(v->{
            PopupMenu popup=new PopupMenu(this,menu);popup.getMenu().add("Device Support");
            popup.setOnMenuItemClickListener(item->{showDeviceSupport();return true;});popup.show();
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
        create=button(detail,"Create CSR…",()->{IdentityRow row=selected();if(row==null)return;if(row.hasKey)showSubjectDialog(row);else app.requestApproval(row.alias);});
        csr=button(detail,"Export CSR",()->export(selectedAlias(),"csr"));
        bundle=button(detail,"Export enrollment bundle",()->export(selectedAlias(),"bundle"));
        importCert=button(detail,"Import issued certificate",()->{
            importAlias=selectedAlias();
            startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*").addCategory(Intent.CATEGORY_OPENABLE),IMPORT);
        });
        detail.addView(text("Have your CA sign the exported CSR, then import its certificate here. CSR creation works for first enrollment and later certificate replacement.",13,MUTED));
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
    @Override protected void onResume(){super.onResume();if(!app.isBusy())app.run(null,()->null);}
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
        approvalState.setText(app.managed?"Approved by Android · personal credential manager":"Approve Keybound before adding identities. No device enrollment is required.");
        approve.setVisibility(app.managed?View.GONE:View.VISIBLE);add.setEnabled(!busy&&app.managed);status.setText(app.message);
        if(selected()==null&&!app.rows.isEmpty())app.selectedAlias=app.rows.get(0).alias;
        identities.removeAllViews();
        if(app.rows.isEmpty())identities.addView(text("No identities yet. Add one to create its hardware key and first CSR together.",14,MUTED));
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
            create.setText(row.hasKey?"Create CSR…":"Finish creating identity…");create.setEnabled(!busy&&app.managed);
            csr.setEnabled(!busy&&row.hasKey);bundle.setEnabled(!busy&&row.hasKey);importCert.setEnabled(!busy&&row.hasKey);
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
            AlertDialog.Builder dialog=new AlertDialog.Builder(this).setTitle(result.exportKind==null?"Keybound result":"CSR ready").setMessage(result.message);
            if(result.exportKind==null)dialog.setPositiveButton("OK",(d,w)->app.clearResult(result));
            else dialog.setPositiveButton("Export CSR",(d,w)->{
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
        Bundle args=new Bundle();if(row!=null){args.putString("alias",row.alias);args.putString("name",row.name);CsrSubject subject=CsrSettings.read(app.catalog.store(row.alias).prefs);for(String key:CsrSubject.KEYS)args.putString(key,subject.get(key));}
        SubjectDialog dialog=new SubjectDialog();dialog.setArguments(args);dialog.show(getFragmentManager(),"subject");
    }
    public static final class SubjectDialog extends DialogFragment {
        private EditText name,challenge,authSeconds;private TextView preview;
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
            info.setImageTintList(android.content.res.ColorStateList.valueOf(ACCENT));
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
        @Override public Dialog onCreateDialog(Bundle saved){
            MainActivity activity=(MainActivity)getActivity();boolean fresh=getArguments().getString("alias")==null;
            LinearLayout form=new LinearLayout(activity);form.setOrientation(LinearLayout.VERTICAL);form.setPadding(activity.dp(22),activity.dp(10),activity.dp(22),activity.dp(12));
            if(fresh)name=activity.input(form,"Label in Keybound (optional)",saved==null?"":saved.getString("name",""),301);
            String[] labels={"Username / Common Name (CN) · required","Device description / OU","Organization / O (optional)","Country / C (optional)","State / region / ST (optional)","City / locality / L (optional)","DNS hostnames / SAN (optional)","Email addresses / SAN (optional)"};
            String[] hints={"Server login username","Device name and model","Organization","Two-letter country code","State or region","City","Device DNS hostname","Email address"};
            String device=EnvironmentSuggestions.deviceDescription(activity);
            // Put the fields most useful for device enrollment first.
            int[] order={0,1,6,7,2,3,4,5};
            for(int i:order){String key=CsrSubject.KEYS[i];EditText field=activity.input(form,labels[i],saved==null?getArguments().getString(key,fresh&&key.equals("ou")?device:""):saved.getString(key,""),320+i);field.setHint(hints[i]);fields.put(key,field);}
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
            withInfo(activity,form,account,"Account suggestions","Tap username or email for values from saved identities, or choose an Android account. Country suggestions use your device locale.");
            account.setOnClickListener(v->{try{startActivityForResult(android.accounts.AccountManager.newChooseAccountIntent(null,null,null,"Choose an account to suggest CSR username/email",null,null,null),401);}catch(Exception e){new AlertDialog.Builder(activity).setMessage("Account chooser unavailable: "+KeyboundApp.error(e)).setPositiveButton("OK",null).show();}});
            preview=activity.text("",14,TEXT);preview.setTextIsSelectable(true);
            withInfo(activity,form,preview,"Certificate fields","CN is the exact login username. OU describes the device and may be prefilled from Android's device name and model. Enter actual DNS names in the DNS field, not the device name. SAN fields accept comma-separated values. The CA decides which requested fields appear in the issued certificate.");
            android.text.TextWatcher watcher=new android.text.TextWatcher(){public void beforeTextChanged(CharSequence s,int start,int count,int after){}public void onTextChanged(CharSequence s,int start,int before,int count){updatePreview();}public void afterTextChanged(android.text.Editable s){}};
            for(EditText field:fields.values())field.addTextChangedListener(watcher);updatePreview();
            if(fresh){
                withInfo(activity,form,activity.text("Key type",18,TEXT),"Key type",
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
                form.addView(chooseKey,new LinearLayout.LayoutParams(-1,-2));
                form.addView(activity.text(KeyUse.P256_WARNING,14,0xffffb6a6));
                LinearLayout rsaOptions=new LinearLayout(activity);rsaOptions.setOrientation(LinearLayout.VERTICAL);form.addView(rsaOptions);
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
                withInfo(activity,form,activity.text("Key use",18,TEXT),"Key use",
                    "Both options are off by default. You can combine them, but changing either after creation requires a new key and certificate.");
                unlocked=new CheckBox(activity);unlocked.setText("Require the phone to be unlocked");unlocked.setTextColor(TEXT);
                boolean unlockSupported=Build.VERSION.SDK_INT>=35;unlocked.setEnabled(unlockSupported);
                unlocked.setChecked(unlockSupported&&saved!=null&&saved.getBoolean("use_unlocked",false));
                withInfo(activity,form,unlocked,"Require the phone to be unlocked",unlockSupported
                    ?"Blocks signing while locked. Leave off for background mail sync while locked."
                    :"Available on Android 15 and later.");
                recentAuth=new CheckBox(activity);recentAuth.setText("Require recent authentication");recentAuth.setTextColor(TEXT);
                recentAuth.setChecked(saved!=null&&saved.getBoolean("use_recent_auth",false));
                withInfo(activity,form,recentAuth,"Require recent authentication",
                    "Signing stops when the timer expires, even if the phone stays unlocked. Unlock with an accepted method or use Authenticate for this key.");
                authOptions=new LinearLayout(activity);authOptions.setOrientation(LinearLayout.VERTICAL);form.addView(authOptions);
                authSeconds=activity.input(authOptions,"Authentication window in seconds",saved==null?"300":saved.getString("use_auth_seconds","300"),304);
                authSeconds.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
                authOptions.addView(activity.text("Accepted authentication",13,MUTED));
                authMethod=new Spinner(activity);authMethod.setContentDescription("Accepted authentication");
                ArrayAdapter<String> methods=new ArrayAdapter<>(activity,android.R.layout.simple_spinner_item,new String[]{KeyUse.methodLabel(KeyUse.EITHER),KeyUse.methodLabel(KeyUse.PIN),KeyUse.methodLabel(KeyUse.BIOMETRIC)});
                methods.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);authMethod.setAdapter(methods);
                authMethod.setSelection(saved==null?0:saved.getInt("use_auth_index",0));authOptions.addView(authMethod);
                authOptions.setVisibility(recentAuth.isChecked()?View.VISIBLE:View.GONE);
                recentAuth.setOnCheckedChangeListener((v,checked)->authOptions.setVisibility(checked?View.VISIBLE:View.GONE));
                challenge=activity.input(form,"CA attestation challenge (optional hex)",saved==null?"":saved.getString("challenge",""),303);challenge.setHint("Blank = random challenge");
            }else form.addView(activity.text("Creates a CSR using this identity’s existing key. Works before the first certificate is issued and for later replacements.",13,MUTED));
            ScrollView scroll=new ScrollView(activity);scroll.addView(form);
            return new AlertDialog.Builder(activity).setTitle(fresh?"Add identity":"Create CSR · "+getArguments().getString("name",""))
                .setView(scroll).setNegativeButton("Cancel",null).setPositiveButton(fresh?"Create identity":"Create CSR",null).create();
        }
        @Override public void onStart(){
            super.onStart();((AlertDialog)getDialog()).getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
                CsrSubject subject;try{subject=subject();}catch(IllegalArgumentException e){updatePreview();new AlertDialog.Builder(getActivity()).setTitle("Check CSR fields").setMessage(e.getMessage()).setPositiveButton("OK",null).show();return;}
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
                        String newAlias=app.catalog.draft(label,subject,key,ch,use,raw);
                        app.main.post(()->{app.selectedAlias=newAlias;app.requestApproval(newAlias);});return "Preparing Android approval for the new identity.";
                    });
                }else{IdentityStore store=app.catalog.store(alias);app.runForExport("Creating CSR for CN="+subject.cn()+"…",alias,"csr",()->store.createCsr(subject));}
                dismiss();
            });
        }
        @Override public void onActivityResult(int request,int result,Intent data){
            super.onActivityResult(request,result,data);
            if(request!=401||result!=Activity.RESULT_OK||data==null)return;
            String account=data.getStringExtra(android.accounts.AccountManager.KEY_ACCOUNT_NAME);if(account==null||account.trim().isEmpty())return;
            List<String> choices=new ArrayList<>();List<Runnable> actions=new ArrayList<>();
            try{CsrSubject.commonName(account);choices.add("Use account name as CN: "+account);actions.add(()->fields.get("cn").setText(account));}catch(IllegalArgumentException ignored){}
            int at=account.indexOf('@');
            if(at>0){String local=account.substring(0,at);try{CsrSubject.commonName(local);choices.add("Use local part as CN: "+local);actions.add(()->fields.get("cn").setText(local));}catch(IllegalArgumentException ignored){} }
            try{new CsrSubject(Map.of("cn","validation","email",account));choices.add("Use as email SAN: "+account);actions.add(()->fields.get("email").setText(account));}catch(IllegalArgumentException ignored){}
            if(choices.isEmpty()){new AlertDialog.Builder(getActivity()).setMessage("This account name cannot be used as a CN or email SAN. Enter the server username manually.").setPositiveButton("OK",null).show();return;}
            new AlertDialog.Builder(getActivity()).setTitle("Account suggestions — choose the server identity").setItems(choices.toArray(new String[0]),(d,which)->actions.get(which).run()).setNegativeButton("Cancel",null).show();
        }
        @Override public void onSaveInstanceState(Bundle saved){
            super.onSaveInstanceState(saved);for(String key:CsrSubject.KEYS)saved.putString(key,fields.get(key).getText().toString());
            if(name!=null){saved.putString("name",name.getText().toString());saved.putString("challenge",challenge.getText().toString());saved.putString("enrollment_key",enrollmentKey.id);
                saved.putBoolean("rsa_raw_compat",rawRsa.isChecked());saved.putBoolean("use_unlocked",unlocked.isChecked());saved.putBoolean("use_recent_auth",recentAuth.isChecked());
                saved.putString("use_auth_seconds",authSeconds.getText().toString());saved.putInt("use_auth_index",authMethod.getSelectedItemPosition());}
        }
    }
    private void export(String alias,String kind){
        IdentityFiles.validateAlias(alias);exportAlias=alias;exportKind=kind;
        startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
            .setType(kind.equals("bundle")?"application/zip":"application/pkcs10")
            .putExtra(Intent.EXTRA_TITLE,kind.equals("bundle")?alias+"-enrollment.zip":alias+".csr"),EXPORT);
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
                byte[] bytes=kind.equals("bundle")?store.enrollmentBundle():store.csrBytes();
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
