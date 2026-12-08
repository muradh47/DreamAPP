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
    private EditText server, username, password, deviceKey;
    private TextView status;
    private Button refresh, connect, logout;
    private final SharedPreferences.OnSharedPreferenceChangeListener listener = (prefs, key) -> renderStatus();

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().setStatusBarColor(Color.rgb(28, 16, 49));
        getWindow().setNavigationBarColor(Color.rgb(28, 16, 49));
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(24), dp(28), dp(24), dp(24));
        content.setBackgroundColor(Color.rgb(29, 19, 48));
        scroll.addView(content, new ScrollView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        setContentView(scroll);
        label(content, "Dream IPTV Connector", 28);
        label(content, "Sync live TV, movies and series to DTV Service Updates.", 16);
        status = label(content, "", 17);

        server = field(content, "Xtream server URL", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        username = field(content, "Xtream username", InputType.TYPE_CLASS_TEXT);
        password = field(content, "Xtream password", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        try {
            JSONObject saved=readSettings(this);
            if(saved!=null){server.setText(saved.getString("url"));username.setText(saved.getString("username"));password.setText(saved.getString("password"));}
        } catch(Exception ignored) {}
        deviceKey = field(content, "Device key from admindtv.com/admin", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        connect = addButton(content, "Connect and sync", () -> startSync(true));
        refresh = addButton(content, "Sync now", () -> startSync(false));
        logout = addButton(content, "Log out", () -> {
            getSystemService(JobScheduler.class).cancel(JOB);
            preferences(this).edit().clear().apply();
            server.setText(""); username.setText(""); password.setText(""); deviceKey.setText("");
            renderStatus();
        });
        renderStatus();
        if(preferences(this).contains("settings"))startSync(false);
    }

    @Override protected void onStart() {
        super.onStart();
        preferences(this).registerOnSharedPreferenceChangeListener(listener);
        renderStatus();
    }
    @Override protected void onStop() {
        preferences(this).unregisterOnSharedPreferenceChangeListener(listener);
        super.onStop();
    }

    private void renderStatus() {
        SharedPreferences prefs=preferences(this);
        boolean configured=prefs.contains("settings");
        for(android.view.View field:new android.view.View[]{server,username,password,deviceKey,connect})field.setVisibility(configured?android.view.View.GONE:android.view.View.VISIBLE);
        refresh.setVisibility(configured?android.view.View.VISIBLE:android.view.View.GONE);
        logout.setVisibility(refresh.getVisibility());
        logout.setEnabled(!foregroundSync);
        refresh.setEnabled(configured&&!foregroundSync);
        String message=prefs.getString("status",configured?"Waiting for catalogue sync.":"Enter the device key from DTV admin.");
        long time=prefs.getLong("lastSync",0);
        if(time>0)message+="\nLast successful sync: "+DateFormat.getDateTimeInstance().format(new Date(time));
        status.setText((configured?"Signed in\n":"")+message);
    }

    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }
    private TextView label(LinearLayout parent,String value,int size) {
        TextView view=new TextView(this);
        view.setText(value); view.setTextSize(size); view.setTextColor(Color.WHITE);
        view.setPadding(0,0,0,dp(12)); parent.addView(view); return view;
    }
    private EditText field(LinearLayout parent,String hint,int type) {
        EditText view=new EditText(this);
        view.setSaveEnabled(false); view.setHint(hint); view.setInputType(type); view.setSingleLine(true);
        view.setTextColor(Color.WHITE); view.setHintTextColor(Color.rgb(207,193,226));
        parent.addView(view); return view;
    }
    private Button addButton(LinearLayout parent,String title,Runnable click) {
        Button button=new Button(this); button.setText(title); button.setAllCaps(false);
        button.setOnClickListener(view -> click.run()); parent.addView(button); return button;
    }

    private boolean foregroundSync;
    private void startSync(boolean pairing) {
        if(foregroundSync)return;
        String code=deviceKey.getText().toString().trim();
        if(pairing&&(!code.isEmpty()||!preferences(this).contains("settings"))&&!code.matches("[a-f0-9]{48}")){status.setText("Enter the device key from DTV admin.");return;}
        String url=server.getText().toString().trim().replaceFirst("/+$","");
        String user=username.getText().toString(), pass=password.getText().toString();
        if(pairing){
            try {
                java.net.URI uri=new java.net.URI(url);
                if(!("http".equalsIgnoreCase(uri.getScheme())||"https".equalsIgnoreCase(uri.getScheme()))||uri.getHost()==null||uri.getUserInfo()!=null||uri.getRawQuery()!=null||uri.getFragment()!=null)throw new Exception();
            } catch(Exception error){status.setText("Enter the full Xtream server URL, including the port if required.");return;}
            if(user.isEmpty()||pass.isEmpty()){status.setText("Enter your Xtream username and password.");return;}
        }
        foregroundSync=true;
        refresh.setEnabled(false); logout.setEnabled(false);
        status.setText(pairing?"Connecting to DTV Service Updates…":"Fetching the catalogue…");
        SYNC.execute(() -> {
            try {
                JSONObject settings=pairing&&!code.isEmpty()?redeemDeviceKey(code):readSettings(this);
                if(settings==null)throw new SyncFailure("Connect using a device key first.");
                if(pairing){
                    settings.put("url",url).put("username",user).put("password",pass);
                    writeSettings(this,settings);
                    runOnUiThread(() -> {deviceKey.setText("");status.setText("Device paired. Fetching the Xtream catalogue…");});
                }
                // A scheduler restriction must never prevent the foreground sync.
                boolean scheduled=false;
                try {
                    JobScheduler scheduler=getSystemService(JobScheduler.class);
                    JobInfo background=new JobInfo.Builder(JOB,new ComponentName(this,SyncJob.class))
                        .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPeriodic(15*60*1000L).setPersisted(true).build();
                    scheduled=scheduler.schedule(background)==JobScheduler.RESULT_SUCCESS;
                } catch(RuntimeException unavailable) { /* Manual sync remains available. */ }
                preferences(this).edit().putBoolean("scheduleFailed",!scheduled).apply();
                syncAndSave(this,settings);
            }catch(Exception error){
                preferences(this).edit().putString("status",error instanceof SyncFailure?error.getMessage():"Connection failed. Check the phone’s network and try again.").apply();
            }finally{runOnUiThread(() -> {foregroundSync=false;renderStatus();});}
        });
    }
    private static JSONObject redeemDeviceKey(String code) throws Exception {
        HttpURLConnection conn=open("https://admindtv.com/android-pair");
        try {
            conn.setRequestMethod("POST");
            conn.setRequestProperty("Authorization","Bearer "+code);
            int status=conn.getResponseCode();
            try(InputStream in=status==200?conn.getInputStream():conn.getErrorStream()){
                JSONObject result=in==null?new JSONObject():new JSONObject(read(in,65536));
                if(status!=200)throw new SyncFailure(result.optString("error","DTV pairing returned HTTP "+status+"."));
                result.getString("deviceKey");
                return result;
            }
        }finally{conn.disconnect();}
    }
    private static void syncAndSave(Context context,JSONObject settings) throws Exception {
        JSONObject result=sendCatalogue(settings);
        if(Thread.currentThread().isInterrupted())return;
        JSONObject totals=result.getJSONObject("counts");
        String message="Connected and synced · "+totals.getInt("live")+" channels · "+totals.getInt("movies")
                +" movies · "+totals.getInt("series")+" series";
        if("baseline_saved".equals(result.optString("status")))message+="\nFirst catalogue saved.";
        else if("delivery_pending".equals(result.optString("status")))message+="\nTelegram delivery is pending.";
        if(preferences(context).getBoolean("scheduleFailed",false))message+="\nAndroid could not enable background sync. Use Sync now.";
        preferences(context).edit().putString("status",message).putLong("lastSync",System.currentTimeMillis()).apply();
    }

    public static class SyncJob extends JobService {
        private final java.util.Map<Integer, Future<?>> running = new java.util.concurrent.ConcurrentHashMap<>();
        @Override public boolean onStartJob(JobParameters params) {
            running.put(params.getJobId(),SYNC.submit(() -> {
                try {
                    JSONObject settings=readSettings(this);
                    if(settings!=null)syncAndSave(this,settings);
                } catch(Exception error) {
                    if(!Thread.currentThread().isInterrupted())
                        preferences(this).edit().putString("status",error instanceof SyncFailure?error.getMessage():"Sync failed. Check your network and try again.").apply();
                } finally { if(!Thread.currentThread().isInterrupted())jobFinished(params,false); }
            }));
            return true;
        }
        @Override public boolean onStopJob(JobParameters params) {
            Future<?> task=running.remove(params.getJobId());
            if(task!=null)task.cancel(true);
            return params.getJobId()==JOB;
        }
    }

    private static final class SyncFailure extends IOException {
        SyncFailure(String message) { super(message); }
    }
    private static JSONObject sendCatalogue(JSONObject settings) throws Exception {
        String[][] types={{"live","get_live_categories","get_live_streams","stream_id"},{"movies","get_vod_categories","get_vod_streams","stream_id"},{"series","get_series_categories","get_series","series_id"}};
        JSONObject catalogue=new JSONObject();
        for(String[] type:types) {
            if(Thread.currentThread().isInterrupted())throw new InterruptedException();
            try {
            JSONArray sourceCategories=readList(settings,type[1]),categories=new JSONArray();
            for(int i=0;i<sourceCategories.length();i++) {
                JSONObject row=sourceCategories.getJSONObject(i);
                categories.put(new JSONObject().put("category_id",row.getString("category_id")).put("category_name",row.getString("category_name")));
            }
            JSONArray sourceItems=readList(settings,type[2]),items=new JSONArray();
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
                if(status>=400||!result.optBoolean("checked"))throw new SyncFailure(status==401?"Create a new device key in DTV admin.":result.optString("error","DTV sync returned HTTP "+status+"."));
                return result;
            }
        } catch(SyncFailure specific){throw specific;} catch(IOException | org.json.JSONException error){throw new SyncFailure("Catalogue read successfully. The website did not confirm the upload. Tap Sync now to retry.");} finally {conn.disconnect();}
    }

    private static JSONArray readList(JSONObject settings,String action) throws Exception {
        String base=settings.getString("url");
        if(!base.endsWith("/player_api.php"))base+="/player_api.php";
        String url=base+"?username="+encode(settings.getString("username"))+"&password="+encode(settings.getString("password"))+"&action="+action;
        HttpURLConnection conn=open(url);
        try {
            conn.setRequestProperty("User-Agent","DreamIPTV-Android");
            int code=conn.getResponseCode();
            if(code!=200)throw new SyncFailure("The Xtream server returned HTTP "+code+" while reading "+action+".");
            try(InputStream input=conn.getInputStream()){return new JSONArray(read(input,MAX_BODY));}
        } catch(org.json.JSONException invalid){
            throw new SyncFailure("Xtream returned an invalid list for "+action+". The previous catalogue was kept.");
        } catch(java.net.SocketTimeoutException timeout){
            throw new SyncFailure("Xtream timed out while reading "+action+". Tap Sync now to retry.");
        } catch(SyncFailure specific){throw specific;
        } catch(IOException unavailable){
            throw new SyncFailure("Could not reach the Xtream server while reading "+action+". Check the server address and port in the app.");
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
