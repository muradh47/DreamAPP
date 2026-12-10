package com.monkeyiptv.player;

import android.app.Activity;
import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.ComponentName;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.os.Bundle;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.text.InputType;
import android.util.Base64;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.text.DateFormat;
import java.util.Date;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

public class MainActivity extends Activity {
    private static final String ENDPOINT = "https://admindtv.com/android-sync";
    private static final int JOB = 8401;
    private static final int MAX_BODY = 24 * 1024 * 1024;
    private static final ExecutorService SYNC = Executors.newSingleThreadExecutor();
    private static final String SERVER="http://tvplug.xyz:8880";
    private EditText username,password;
    private TextView status,timer;
    private LinearLayout form;
    private android.widget.Spinner interval;
    private final int[] minutes={0,10,15,30,60};
    private Button refresh,connect,logout,settingsButton;
    private boolean editing;
    private LinearLayout home,account,adminPanel;
    private TextView setupFeedback;
    private int screen;
    private final Button[] tabs=new Button[3];
    private final TextView[] totalsViews=new TextView[3];
    private TextView diagnostics;
    private ScrollView connectorPage;
    private android.webkit.WebView adminWeb;
    private final android.os.Handler clock=new android.os.Handler(android.os.Looper.getMainLooper());
    private long due(){
        SharedPreferences p=preferences(this);
        return Math.max(p.getLong("attempt",0),p.getLong("lastSync",0))+p.getInt("minutes",10)*60000L;
    }
    private final Runnable tick=new Runnable(){public void run(){
        SharedPreferences p=preferences(MainActivity.this);
        if(p.contains("settings") && !editing && !foregroundSync && p.getInt("minutes",10)>0 && System.currentTimeMillis()>=due())startSync(false);
        updateTimer();clock.postDelayed(this,1000);
    }};
    private void updateTimer(){
        SharedPreferences p=preferences(this);
        long seconds=Math.max(0,(due()-System.currentTimeMillis()+999)/1000);
        timer.setText(p.getInt("minutes",10)==0?"Automatic checks off":String.format(java.util.Locale.UK,"Next check while open   %02d:%02d",seconds/60,seconds%60));
    }
    private final SharedPreferences.OnSharedPreferenceChangeListener listener=(p,k)->renderStatus();
    private LinearLayout card(LinearLayout parent){
        LinearLayout panel=new LinearLayout(this);panel.setOrientation(1);
        android.graphics.drawable.GradientDrawable shape=new android.graphics.drawable.GradientDrawable();
        shape.setColor(Color.WHITE);shape.setCornerRadius(dp(20));panel.setBackground(shape);
        panel.setPadding(dp(20),dp(18),dp(20),dp(18));
        LinearLayout.LayoutParams params=new LinearLayout.LayoutParams(-1,-2);params.bottomMargin=dp(14);
        parent.addView(panel,params);return panel;
    }
    @Override public void onCreate(Bundle state){
        super.onCreate(state);
        setTheme(android.R.style.Theme_Material_Light_NoActionBar);
        getWindow().setStatusBarColor(0xff482678);
        ScrollView scroll=new ScrollView(this);scroll.setFillViewport(true);scroll.setBackgroundColor(0xfff3eff9);
        scroll.setOnApplyWindowInsetsListener((v,insets)->{v.setPadding(0,insets.getSystemWindowInsetTop(),0,insets.getSystemWindowInsetBottom());return insets;});
        connectorPage=scroll;setContentView(scroll);
        LinearLayout page=new LinearLayout(this);page.setOrientation(1);page.setPadding(dp(20),dp(24),dp(20),dp(20));scroll.addView(page);
        TextView title=label(page,"DTV Service Updates",30);title.setTypeface(android.graphics.Typeface.DEFAULT,1);
        LinearLayout nav=new LinearLayout(this);page.addView(nav);
        String[] destinations={"Overview","Connection","Admin"};
        for(int i=0;i<destinations.length;i++){final int n=i;tabs[i]=addButton(nav,destinations[i],()->showScreen(n));LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,dp(50),1);lp.setMargins(dp(2),dp(3),dp(2),dp(16));tabs[i].setLayoutParams(lp);}
        home=new LinearLayout(this);home.setOrientation(1);page.addView(home);
        account=new LinearLayout(this);account.setOrientation(1);page.addView(account);
        adminPanel=new LinearLayout(this);adminPanel.setOrientation(1);page.addView(adminPanel);
        LinearLayout dashboard=card(home);dashboard.setBackground(surface(0xff382057,20));TextView heading=label(dashboard,"Catalogue sync",24);heading.setTypeface(android.graphics.Typeface.DEFAULT,1);heading.setTextColor(Color.WHITE);
        status=label(dashboard,"",16);status.setTextColor(0xffede2fb);timer=label(dashboard,"",16);timer.setTextColor(Color.WHITE);
        refresh=addButton(dashboard,"Sync now",()->startSync(false));
        LinearLayout metrics=card(home);label(metrics,"Latest catalogue",20);LinearLayout strip=new LinearLayout(this);metrics.addView(strip);int index=0;for(String kind:new String[]{"Live TV","Movies","Series"}){LinearLayout column=new LinearLayout(this);column.setOrientation(1);strip.addView(column,new LinearLayout.LayoutParams(0,-2,1));totalsViews[index++]=label(column,"—",22);label(column,kind,14);}
        LinearLayout health=card(home);label(health,"Background checks",20);diagnostics=label(health,"",16);
        settingsButton=addButton(health,"Connection settings",()->showScreen(1));
        LinearLayout admin=card(adminPanel);label(admin,"Service admin",22);
        String[][] sections={{"Groups","Catalogue"},{"Messages","Activity"},{"Settings"}};
        for(String[] pair:sections){
            LinearLayout row=new LinearLayout(this);admin.addView(row);
            for(String section:pair){Button tile=addButton(row,section+"  ›",()->openAdmin(section));LinearLayout.LayoutParams size=new LinearLayout.LayoutParams(0,dp(54),1);size.setMargins(dp(3),dp(3),dp(3),dp(3));tile.setLayoutParams(size);tile.setBackgroundTintList(null);tile.setBackground(surface(0xffefe7f8,12));tile.setTextColor(0xff48265f);}
        }
        form=card(account);label(form,"Connection settings",22);label(form,SERVER,16);
        username=field(form,"Xtream username",InputType.TYPE_CLASS_TEXT);
        password=field(form,"Xtream password",InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_PASSWORD);
        label(form,"Automatic refresh",17);interval=new android.widget.Spinner(this);
        interval.setAdapter(new android.widget.ArrayAdapter<String>(this,android.R.layout.simple_spinner_dropdown_item,new String[]{"Off","10 minutes · Android may defer background checks","15 minutes","30 minutes","60 minutes"}));form.addView(interval);
        for(int i=0;i<minutes.length;i++)if(minutes[i]==preferences(this).getInt("minutes",10))interval.setSelection(i);
        try{JSONObject saved=readSettings(this);if(saved!=null){username.setText(saved.getString("username"));password.setText(saved.getString("password"));editing=!SERVER.equals(saved.optString("url"));}}catch(Exception ignored){editing=true;}
        addButton(form,"Android background settings",()->startActivity(new android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,android.net.Uri.parse("package:"+getPackageName()))));
        setupFeedback=label(form,"",16);
        connect=addButton(form,"Save and sync",()->startSync(true));
        logout=addButton(account,"Log out",()->{
            cancelChecks(this);preferences(this).edit().clear().apply();
            username.setText("");password.setText("");interval.setSelection(1);showScreen(1);
        });showScreen(preferences(this).contains("settings")&&!editing?0:1);
    }
    private void showScreen(int n){
        screen=n;editing=n==1;
        LinearLayout[] panels={home,account,adminPanel};
        for(int i=0;i<panels.length;i++){panels[i].setVisibility(i==n?android.view.View.VISIBLE:android.view.View.GONE);tabs[i].setTextColor(i==n?Color.WHITE:0xff48265f);tabs[i].setBackgroundTintList(android.content.res.ColorStateList.valueOf(i==n?0xff56347d:0xffebe4f3));}
        connectorPage.scrollTo(0,0);renderStatus();
    }
    private void openAdmin(String section){
        LinearLayout panel=new LinearLayout(this);panel.setOrientation(1);panel.setFitsSystemWindows(true);
        addButton(panel,"Back to connector",this::closeAdmin);
        adminWeb=new android.webkit.WebView(this);
        adminWeb.getSettings().setJavaScriptEnabled(true);
        adminWeb.getSettings().setAllowFileAccess(false);adminWeb.getSettings().setAllowContentAccess(false);
        adminWeb.getSettings().setMixedContentMode(android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        adminWeb.setWebChromeClient(new android.webkit.WebChromeClient());
        adminWeb.setWebViewClient(new android.webkit.WebViewClient(){
            @Override public boolean shouldOverrideUrlLoading(android.webkit.WebView view,String url){
                android.net.Uri u=android.net.Uri.parse(url);
                if("https".equals(u.getScheme()) && "admindtv.com".equals(u.getHost()) && !u.getPath().startsWith("/downloads/"))return false;
                if("https".equals(u.getScheme()))try{startActivity(new android.content.Intent(android.content.Intent.ACTION_VIEW,u));}catch(android.content.ActivityNotFoundException ignored){}
                return true;
            }
        });
        panel.addView(adminWeb,new LinearLayout.LayoutParams(-1,0,1));setContentView(panel);
        adminWeb.loadUrl("https://admindtv.com/admin#"+section);
    }
    private void closeAdmin(){
        setContentView(connectorPage);
        if(adminWeb!=null){((ViewGroup)adminWeb.getParent()).removeView(adminWeb);adminWeb.destroy();adminWeb=null;}
    }
    @Override public void onBackPressed(){if(adminWeb!=null)closeAdmin();else super.onBackPressed();}
    private static void cancelChecks(Context context){
        JobScheduler scheduler=context.getSystemService(JobScheduler.class);
        scheduler.cancel(JOB);scheduler.cancel(JOB+1);scheduler.cancel(JOB+2);
    }
    private static synchronized void scheduleNext(Context context,int completed,boolean reset){
        SharedPreferences prefs=preferences(context);
        JobScheduler scheduler=context.getSystemService(JobScheduler.class);
        int minutes=prefs.getInt("minutes",10);
        if(minutes==0||!prefs.contains("settings")){cancelChecks(context);return;}

        boolean ok=true;
        try{
            long recovery=Math.max(30,minutes*2)*60000L;
            boolean hasRecovery=false;
            for(JobInfo scheduled:scheduler.getAllPendingJobs())if(scheduled.getId()==JOB && scheduled.getIntervalMillis()==recovery)hasRecovery=true;
            if(!hasRecovery)scheduler.schedule(new JobInfo.Builder(JOB,new ComponentName(context,SyncJob.class)).setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPeriodic(recovery).setPersisted(true).build());
            int next=completed==JOB+1?JOB+2:JOB+1;
            for(JobInfo job:scheduler.getAllPendingJobs()){
                if(job.getId()!=JOB+1 && job.getId()!=JOB+2)continue;
                if(job.getId()==completed)continue;
                if(!reset && prefs.getInt("scheduledMinutes",-1)==minutes)return;
                scheduler.cancel(job.getId());
            }
            long delay=minutes*60000L;
            JobInfo job=new JobInfo.Builder(next,new ComponentName(context,SyncJob.class))
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setMinimumLatency(delay).setPersisted(true).build();
            ok=scheduler.schedule(job)==JobScheduler.RESULT_SUCCESS;
        }catch(RuntimeException error){ok=false;}
        prefs.edit().putBoolean("scheduleFailed",!ok).putInt("scheduledMinutes",minutes).apply();
    }
    private void ensureSchedule(){scheduleNext(this,0,false);}
    @Override protected void onStart(){super.onStart();if(preferences(this).contains("settings"))ensureSchedule();preferences(this).registerOnSharedPreferenceChangeListener(listener);renderStatus();clock.post(tick);}
    @Override protected void onStop(){clock.removeCallbacks(tick);preferences(this).unregisterOnSharedPreferenceChangeListener(listener);super.onStop();}
    private void renderStatus(){
        SharedPreferences p=preferences(this);boolean linked=p.contains("settings");
        int visible=android.view.View.VISIBLE,gone=android.view.View.GONE;
        form.setVisibility(visible);settingsButton.setVisibility(linked?visible:gone);
        refresh.setVisibility(linked?visible:gone);logout.setVisibility(linked?visible:gone);timer.setVisibility(linked?visible:gone);
        settingsButton.setText("Connection settings");refresh.setEnabled(!foregroundSync);logout.setEnabled(!foregroundSync);connect.setEnabled(!foregroundSync);
        refresh.setText(foregroundSync?"Checking catalogue…":"Sync now");
        String message=foregroundSync?"Sync in progress…":p.getString("status",linked?"Ready to sync":"Set up your Xtream login in Connection.");
        long time=p.getLong("lastSync",0);
        long background=p.getLong("backgroundAttempt",0);
        if(linked && background>0)message+="\nLast background check started  "+DateFormat.getDateTimeInstance().format(new Date(background));
        status.setText(message+(time>0?"\nLast successful check  "+DateFormat.getDateTimeInstance().format(new Date(time)):""));
        String[] kinds={"live","movies","series"};
        for(int i=0;i<kinds.length;i++){int n=p.getInt("count_"+kinds[i],-1);totalsViews[i].setText(n<0?"—":java.text.NumberFormat.getIntegerInstance().format(n));}
        boolean restricted=android.os.Build.VERSION.SDK_INT>=28 && getSystemService(android.app.ActivityManager.class).isBackgroundRestricted();
        boolean queued=false;for(JobInfo job:getSystemService(JobScheduler.class).getAllPendingJobs())if(job.getId()==JOB+1||job.getId()==JOB+2)queued=true;
        diagnostics.setText(!linked?"Link the connector to enable scanning.":p.getInt("minutes",10)==0?"Automatic checks off":restricted?"Android restricts this app. Open Connection settings, then Android background settings.":queued?"Scheduled · "+p.getInt("minutes",10)+" minute target":"No pending scan detected. Open Connection settings and save.");
        updateTimer();
    }
    private android.graphics.drawable.GradientDrawable surface(int color,int radius){
        android.graphics.drawable.GradientDrawable shape=new android.graphics.drawable.GradientDrawable();shape.setColor(color);shape.setCornerRadius(dp(radius));return shape;
    }
    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }
    private TextView label(LinearLayout parent,String value,int size) {
        TextView view=new TextView(this);
        view.setText(value); view.setTextSize(size); view.setTextColor(0xff332045);
        view.setPadding(0,0,0,dp(12)); parent.addView(view); return view;
    }
    private EditText field(LinearLayout parent,String hint,int type) {
        EditText view=new EditText(this);
        view.setSaveEnabled(false); view.setHint(hint); view.setInputType(type); view.setSingleLine(true);
        view.setTextColor(0xff332045); view.setHintTextColor(0xff705e7f);
        parent.addView(view); return view;
    }
    private Button addButton(LinearLayout parent,String title,Runnable click) {
        Button button=new Button(this); button.setText(title);button.setBackground(surface(0xff634091,12));button.setMinHeight(dp(48)); button.setAllCaps(false); button.setBackgroundTintList(android.content.res.ColorStateList.valueOf(0xff634091));button.setTextColor(Color.WHITE);
        button.setOnClickListener(view -> click.run()); parent.addView(button); return button;
    }

    private boolean foregroundSync;
    private void startSync(boolean pairing) {
        if(foregroundSync)return;
        String url=SERVER;
        int selected=minutes[interval.getSelectedItemPosition()];
        String user=username.getText().toString(), pass=password.getText().toString();
        if(pairing){
            try {
                java.net.URI uri=new java.net.URI(url);
                if(!("http".equalsIgnoreCase(uri.getScheme())||"https".equalsIgnoreCase(uri.getScheme()))||uri.getHost()==null||uri.getUserInfo()!=null||uri.getRawQuery()!=null||uri.getFragment()!=null)throw new Exception();
            } catch(Exception error){status.setText("Enter the full Xtream server URL, including the port if required.");return;}
            if(user.isEmpty()||pass.isEmpty()){setupFeedback.setText("Enter your Xtream username and password.");return;}
        }
        if(pairing)setupFeedback.setText("Saving connection…");
        foregroundSync=true; preferences(this).edit().putLong("attempt",System.currentTimeMillis()).apply();renderStatus();
        refresh.setEnabled(false); logout.setEnabled(false);
        status.setText(pairing?"Connecting to DTV Service Updates…":"Fetching the catalogue…");
        SYNC.execute(() -> {
            try {
                JSONObject settings=readSettings(this);
                if(pairing && (settings==null || preferences(this).getBoolean("relink",false))){
                    if(settings==null)settings=new JSONObject();
                    if(!settings.optBoolean("claimPending")){
                        byte[] random=new byte[24];
                        new java.security.SecureRandom().nextBytes(random);
                        settings.put("deviceKey",asHex(random)).put("claimPending",true);
                    }
                    settings.put("url",url).put("username",user).put("password",pass);
                    writeSettings(this,settings);
                }
                if(settings!=null && settings.optBoolean("claimPending")){
                    claimInstallation(settings.getString("deviceKey"));
                    settings.remove("claimPending");
                    settings.remove("approvalPending");
                    writeSettings(this,settings);
                }
                if(settings==null)throw new SyncFailure("Open Connection settings and save your login.");
                if(pairing){
                    settings.put("url",url).put("username",user).put("password",pass);
                    writeSettings(this,settings);
                    preferences(this).edit().putInt("minutes",selected).remove("relink").apply();
                    runOnUiThread(() -> {setupFeedback.setText("");showScreen(0);status.setText("Device paired. Fetching the Xtream catalogue…");});
                }
                // A scheduler restriction must never prevent the foreground sync.
                ensureSchedule();
                syncAndSave(this,settings);
            }catch(Exception error){
                if(pairing)runOnUiThread(()->setupFeedback.setText(error instanceof SyncFailure?error.getMessage():"Unable to save. Check your network and try again."));
                if(error instanceof LinkExpired)preferences(this).edit().putBoolean("relink",true).apply();
                preferences(this).edit().putString("status",error instanceof SyncFailure?error.getMessage():"Connection failed. Check the phone’s network and try again.").apply();
            }finally{runOnUiThread(() -> {foregroundSync=false;renderStatus();});}
        });
    }
    private static void reportAttempt(JSONObject settings,String state){
        HttpURLConnection conn=null;
        try{conn=open("https://admindtv.com/android-check");conn.setConnectTimeout(4000);conn.setReadTimeout(4000);
            conn.setRequestMethod("POST");conn.setRequestProperty("Authorization","Bearer "+settings.getString("deviceKey"));conn.setRequestProperty("X-Check-State",state);conn.getResponseCode();
        }catch(Exception ignored){}finally{if(conn!=null)conn.disconnect();}
    }
    private void claimInstallation(String deviceKey) throws Exception {
        String ticket=installationTicket();
        HttpURLConnection conn=open("https://admindtv.com/android-install");
        try{
            conn.setRequestMethod("POST");
            conn.setRequestProperty("Authorization","Bearer "+ticket);
            conn.setRequestProperty("Content-Type","application/json");
            conn.setDoOutput(true);
            try(java.io.OutputStream out=conn.getOutputStream()){
                out.write(new JSONObject().put("deviceKey",deviceKey).toString().getBytes(StandardCharsets.UTF_8));
            }
            if(conn.getResponseCode()!=200)throw new SyncFailure("This download could not link. Install a fresh private download from DTV admin.");
        }finally{conn.disconnect();}
    }
    private String installationTicket() throws Exception {
        try(java.io.RandomAccessFile apk=new java.io.RandomAccessFile(getApplicationInfo().sourceDir,"r")){
            apk.seek(apk.length()-22);
            if(Integer.reverseBytes(apk.readInt())!=0x06054b50)throw new IOException("APK directory missing");
            apk.skipBytes(12);
            long central=(Integer.reverseBytes(apk.readInt()) & 0xffffffffL);
            apk.seek(central-24);
            long size=Long.reverseBytes(apk.readLong());
            if(size<24 || size>central-8)throw new IOException("Invalid APK block");
            apk.seek(central-size);
            while(apk.getFilePointer()<central-24){
                long length=Long.reverseBytes(apk.readLong());
                long next=apk.getFilePointer()+length;
                if(length<4 || next>central-24)break;
                int id=Integer.reverseBytes(apk.readInt());
                if(id==0x44545631 && length==52){
                    byte[] bytes=new byte[48];apk.readFully(bytes);
                    String ticket=new String(bytes,StandardCharsets.US_ASCII);
                    if(ticket.matches("[a-f0-9]{48}"))return ticket;
                }
                apk.seek(next);
            }
        }
        throw new SyncFailure("Install your private DTV admin download to link this phone.");
    }
    private static String asHex(byte[] bytes){StringBuilder value=new StringBuilder(bytes.length*2);for(byte b:bytes)value.append(String.format(java.util.Locale.ROOT,"%02x",b&255));return value.toString();}
    private static final class LinkExpired extends SyncFailure {LinkExpired(){super("Open Connection settings and tap Save and sync to reconnect.");}}
    private static void syncAndSave(Context context,JSONObject settings) throws Exception {
        if(!SERVER.equals(settings.optString("url")))throw new SyncFailure("Open Settings and save the login for "+SERVER+".");
        preferences(context).edit().putLong("attempt",System.currentTimeMillis()).apply();
        JSONObject result=sendCatalogue(settings);
        if(Thread.currentThread().isInterrupted())return;
        if(settings.optBoolean("approvalPending")){settings.remove("approvalPending");writeSettings(context,settings);}
        JSONObject totals=result.getJSONObject("counts");
        String message="Connected and synced · "+totals.getInt("live")+" channels · "+totals.getInt("movies")
                +" movies · "+totals.getInt("series")+" series";
        if("baseline_saved".equals(result.optString("status")))message+="\nFirst catalogue saved.";
        else if("delivery_pending".equals(result.optString("status")))message+="\nTelegram delivery is pending.";
        if(preferences(context).getBoolean("scheduleFailed",false))message+="\nAndroid could not enable background sync. Use Sync now.";
        preferences(context).edit().putInt("count_live",totals.getInt("live")).putInt("count_movies",totals.getInt("movies")).putInt("count_series",totals.getInt("series")).putString("status",message).putLong("lastSync",System.currentTimeMillis()).apply();
    }

    public static class SyncJob extends JobService {
        private final java.util.Map<Integer, Future<?>> running = new java.util.concurrent.ConcurrentHashMap<>();
        @Override public boolean onStartJob(JobParameters params) {
            running.put(params.getJobId(),SYNC.submit(() -> {
                try {
                    JSONObject settings=readSettings(this);
                    if(settings!=null && preferences(this).getInt("minutes",10)>0 && (params.getJobId()!=JOB || System.currentTimeMillis()>=preferences(this).getLong("lastSync",0)+preferences(this).getInt("minutes",10)*60000L)){
                        preferences(this).edit().putLong("backgroundAttempt",System.currentTimeMillis()).apply();
                        reportAttempt(settings,"started");
                        syncAndSave(this,settings);
                    }
                } catch(Exception error) {
                    if(error instanceof LinkExpired)preferences(this).edit().putBoolean("relink",true).apply();
                    if(!Thread.currentThread().isInterrupted())
                        preferences(this).edit().putString("status",error instanceof SyncFailure?error.getMessage():"Sync failed. Check your network and try again.").apply();
                    try{JSONObject saved=readSettings(this);if(saved!=null)reportAttempt(saved,"failed");}catch(Exception ignored){}
                } finally { if(!Thread.currentThread().isInterrupted()){scheduleNext(this,params.getJobId(),params.getJobId()!=JOB);jobFinished(params,false);} }
            }));
            return true;
        }
        @Override public boolean onStopJob(JobParameters params) {
            Future<?> task=running.remove(params.getJobId());
            if(task!=null)task.cancel(true);
            return preferences(this).contains("settings") && preferences(this).getInt("minutes",10)>0;
        }
    }

    private static class SyncFailure extends IOException {
        SyncFailure(String message) { super(message); }
    }
    private static final class SourceUnavailable extends IOException {
        SourceUnavailable(String message){super(message);}
    }
    private static JSONObject sendCatalogue(JSONObject settings) throws Exception {
        JSONObject catalogue;
        try {
            catalogue=readCatalogue(settings,SERVER);
        } catch(SourceUnavailable primary){
            if(Thread.currentThread().isInterrupted())throw new InterruptedException();
            try {
                catalogue=readCatalogue(settings,"http://dtvplug.xyz:8880");
            } catch(SourceUnavailable secondary){
                throw new SyncFailure("Both catalogue servers failed. Primary: "+primary.getMessage()+" Alternate: "+secondary.getMessage());
            }
        }
        return uploadCatalogue(settings,catalogue);
    }
    private static JSONObject readCatalogue(JSONObject settings,String server) throws Exception {
        String[][] types={{"live","get_live_categories","get_live_streams","stream_id"},{"movies","get_vod_categories","get_vod_streams","stream_id"},{"series","get_series_categories","get_series","series_id"}};
        JSONObject catalogue=new JSONObject();
        for(String[] type:types) {
            if(Thread.currentThread().isInterrupted())throw new InterruptedException();
            try {
            JSONArray sourceCategories=readList(settings,server,type[1]),categories=new JSONArray();
            for(int i=0;i<sourceCategories.length();i++) {
                JSONObject row=sourceCategories.getJSONObject(i);
                categories.put(new JSONObject().put("category_id",row.getString("category_id")).put("category_name",row.getString("category_name")));
            }
            JSONArray sourceItems=readList(settings,server,type[2]),items=new JSONArray();
            for(int i=0;i<sourceItems.length();i++) {
                JSONObject row=sourceItems.getJSONObject(i);
                JSONObject item=new JSONObject().put(type[3],row.getString(type[3])).put("name",row.getString("name"));
                for(String field:new String[]{"category_id","category_ids","year","genre","director","imdb_id","imdb_rating","rating","duration","runtime","description","plot"}) {
                    Object value=row.opt(field);
                    if(value==null||value==JSONObject.NULL)continue;
                    if(field.equals("category_ids")&&value instanceof JSONArray)item.put(field,value);
                    else if(value instanceof String||value instanceof Number) {
                        String text=String.valueOf(value);
                        if(text.length()<=1000)item.put(field,text);
                    }
                }
                items.put(item);
            }
            catalogue.put(type[0],new JSONObject().put("categories",categories).put("items",items));
            } catch(org.json.JSONException invalid){throw new SyncFailure("Xtream returned an incomplete "+type[0]+" catalogue entry.");}
        }
        return catalogue;
    }
    private static JSONObject uploadCatalogue(JSONObject settings,JSONObject catalogue) throws Exception {
        byte[] body=catalogue.toString().getBytes(StandardCharsets.UTF_8);
        if(body.length>MAX_BODY)throw new SyncFailure("The catalogue is too large to sync in one request.");
        HttpURLConnection conn=open(ENDPOINT);
        try {
            conn.setRequestMethod("POST"); conn.setDoOutput(true); conn.setFixedLengthStreamingMode(body.length);
            conn.setRequestProperty("Authorization","Bearer "+settings.getString("deviceKey"));
            conn.setRequestProperty("Content-Type","application/json");
            try(java.io.OutputStream output=conn.getOutputStream()){output.write(body);}
            int status=conn.getResponseCode();
            try(InputStream input=status<400?conn.getInputStream():conn.getErrorStream()) {
                JSONObject result=input==null?new JSONObject():new JSONObject(read(input,65536));
                if(status==401)throw new LinkExpired();
                if(status>=400||!result.optBoolean("checked"))throw new SyncFailure(status==401?"Create a new device key in DTV admin.":result.optString("error","DTV sync returned HTTP "+status+"."));
                return result;
            }
        } catch(SyncFailure specific){throw specific;} catch(IOException | org.json.JSONException error){throw new SyncFailure("Catalogue read successfully. The website did not confirm the upload. Tap Sync now to retry.");} finally {conn.disconnect();}
    }

    private static JSONArray readList(JSONObject settings,String base,String action) throws Exception {
        if(!base.endsWith("/player_api.php"))base+="/player_api.php";
        String url=base+"?username="+encode(settings.getString("username"))+"&password="+encode(settings.getString("password"))+"&action="+action;
        HttpURLConnection conn=open(url);
        try {
            conn.setRequestProperty("User-Agent","DreamIPTV-Android");
            int code=conn.getResponseCode();
            if(code>=500&&code<=599)throw new SourceUnavailable("HTTP "+code+" reading "+action+".");
            if(code!=200)throw new SyncFailure("The Xtream server returned HTTP "+code+" while reading "+action+".");
            try(InputStream input=conn.getInputStream()){return new JSONArray(read(input,MAX_BODY));}
        } catch(org.json.JSONException invalid){
            throw new SyncFailure("Xtream returned an invalid list for "+action+". The previous catalogue was kept.");
        } catch(java.net.SocketTimeoutException timeout){
            throw new SourceUnavailable("Timeout reading "+action+".");
        } catch(SourceUnavailable | SyncFailure specific){throw specific;
        } catch(IOException unavailable){
            throw new SourceUnavailable("Network error reading "+action+".");
        } finally {conn.disconnect();}
    }

    private static HttpURLConnection open(String url) throws IOException {
        HttpURLConnection conn=(HttpURLConnection)new java.net.URL(url).openConnection();
        conn.setConnectTimeout(12000); conn.setReadTimeout(25000); conn.setInstanceFollowRedirects(false);
        return conn;
    }
    private static String read(InputStream input,int limit) throws IOException {
        ByteArrayOutputStream out=new ByteArrayOutputStream();
        byte[] bytes=new byte[8192];int count;
        while((count=input.read(bytes))!=-1) {
            if(out.size()+count>limit)throw new SyncFailure("The response is too large to sync.");
            out.write(bytes,0,count);
        }
        return new String(out.toByteArray(),StandardCharsets.UTF_8);
    }
    private static String encode(String value) throws Exception {return URLEncoder.encode(value,"UTF-8");}
    private static SharedPreferences preferences(Context context) {return context.getSharedPreferences("dtv_connector",MODE_PRIVATE);}
    private static SecretKey key() throws Exception {
        synchronized(MainActivity.class) {
            String alias="dtv_connector_key";
            KeyStore store=KeyStore.getInstance("AndroidKeyStore");store.load(null);
            if(store.containsAlias(alias))return (SecretKey)store.getKey(alias,null);
            KeyGenerator generator=KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore");
            generator.init(new KeyGenParameterSpec.Builder(alias,KeyProperties.PURPOSE_ENCRYPT|KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build());
            return generator.generateKey();
        }
    }
    private static void writeSettings(Context context,JSONObject settings) throws Exception {
        Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");cipher.init(Cipher.ENCRYPT_MODE,key());
        String data=Base64.encodeToString(cipher.getIV(),Base64.NO_WRAP)+":"+Base64.encodeToString(cipher.doFinal(settings.toString().getBytes(StandardCharsets.UTF_8)),Base64.NO_WRAP);
        if(!preferences(context).edit().putString("settings",data).remove("lastSync").commit())throw new IOException("Unable to save");
    }
    private static JSONObject readSettings(Context context) throws Exception {
        String data=preferences(context).getString("settings",null);
        if(data==null)return null;
        String[] fields=data.split(":",2);
        Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE,key(),new GCMParameterSpec(128,Base64.decode(fields[0],Base64.NO_WRAP)));
        return new JSONObject(new String(cipher.doFinal(Base64.decode(fields[1],Base64.NO_WRAP)),StandardCharsets.UTF_8));
    }
}
