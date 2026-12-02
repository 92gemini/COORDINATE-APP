package it.gemini.coordinate;

import android.app.ActionBar;
import android.app.Activity;
import android.content.ClipData;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Intent;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.DocumentsContract;
import android.provider.MediaStore;
import android.provider.OpenableColumns;
import android.webkit.JavascriptInterface;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;

/**
 * Coordinate GPS: mostra la web app delle coordinate e copia i file GPX
 * direttamente nella cartella Garmin/GPX del GPS collegato con cavo OTG.
 */
public class MainActivity extends Activity {

    static final String APP_URL = "https://92gemini.github.io/COORDINATE/";
    static final int REQ_FILE = 1, REQ_TREE = 2;

    WebView web;
    ValueCallback<Uri[]> fileCb;
    SharedPreferences prefs;
    final Handler handler = new Handler(Looper.getMainLooper());
    boolean connected = false;
    String gpsName = "";
    String lastStatus = "";
    String injectJs = "";

    // ---------- avvio ----------
    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        ActionBar bar = getActionBar();
        if (bar != null) bar.hide();
        prefs = getSharedPreferences("gps", MODE_PRIVATE);
        injectJs = readAsset("inject.js");

        web = new WebView(this);
        setContentView(web);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setAllowFileAccess(false);
        web.addJavascriptInterface(new Bridge(), "AndroidGPS");

        web.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageFinished(WebView view, String url) {
                view.evaluateJavascript(injectJs, null);
                lastStatus = "";
                pushStatus();
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest req) {
                Uri u = req.getUrl();
                String host = u.getHost();
                if (host != null && host.endsWith("github.io")) return false;
                try { startActivity(new Intent(Intent.ACTION_VIEW, u)); } catch (Exception ignored) { }
                return true; // link esterni (Google Maps) fuori dall'app
            }
        });

        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onShowFileChooser(WebView view, ValueCallback<Uri[]> cb, FileChooserParams params) {
                if (fileCb != null) fileCb.onReceiveValue(null);
                fileCb = cb;
                Intent i = params.createIntent();
                i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
                try {
                    startActivityForResult(i, REQ_FILE);
                } catch (Exception e) {
                    fileCb = null;
                    return false;
                }
                return true;
            }
        });

        web.loadUrl(APP_URL);
        handleIntent(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleIntent(intent);
    }

    @Override
    protected void onResume() {
        super.onResume();
        handler.removeCallbacks(poll);
        handler.post(poll);
    }

    @Override
    protected void onPause() {
        super.onPause();
        handler.removeCallbacks(poll);
    }

    @Override
    public void onBackPressed() {
        if (web != null && web.canGoBack()) web.goBack();
        else super.onBackPressed();
    }

    // controllo del GPS ogni 2 secondi mentre l'app è aperta
    final Runnable poll = new Runnable() {
        @Override
        public void run() {
            checkGps();
            handler.postDelayed(this, 2000);
        }
    };

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == REQ_FILE) {
            Uri[] out = null;
            if (res == RESULT_OK && data != null) {
                ClipData clip = data.getClipData();
                if (clip != null) {
                    out = new Uri[clip.getItemCount()];
                    for (int i = 0; i < clip.getItemCount(); i++) out[i] = clip.getItemAt(i).getUri();
                } else if (data.getData() != null) {
                    out = new Uri[]{data.getData()};
                }
            }
            if (fileCb != null) fileCb.onReceiveValue(out);
            fileCb = null;
        } else if (req == REQ_TREE) {
            if (res == RESULT_OK && data != null && data.getData() != null) {
                Uri tree = data.getData();
                try {
                    getContentResolver().takePersistableUriPermission(tree,
                            Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
                    prefs.edit().putString("tree", tree.toString()).apply();
                    gpsName = "";
                    toast("GPS memorizzato: da ora lo riconosco da solo");
                } catch (Exception e) {
                    toast("Non riesco a usare questa cartella: scegli la memoria del GPS");
                }
                checkGps();
            }
        }
    }

    // ---------- file ricevuti da altre app (Condividi / Apri con) ----------
    void handleIntent(Intent intent) {
        if (intent == null) return;
        String action = intent.getAction();
        Uri uri = null;
        if (Intent.ACTION_SEND.equals(action)) uri = intent.getParcelableExtra(Intent.EXTRA_STREAM);
        else if (Intent.ACTION_VIEW.equals(action)) uri = intent.getData();
        if (uri == null) return;
        try {
            String name = displayName(uri);
            if (name == null) name = "coordinate.gpx";
            if (!name.toLowerCase().endsWith(".gpx")) {
                toast("Il GPS Garmin legge solo file .gpx");
                return;
            }
            byte[] data;
            try (InputStream in = getContentResolver().openInputStream(uri)) {
                data = readAll(in);
            }
            queue(name, data);
            toast(name + " pronto: lo copio sul GPS appena è collegato");
            checkGps();
        } catch (Exception e) {
            toast("Non riesco a leggere il file");
        }
    }

    // ---------- GPS ----------
    Uri tree() {
        String t = prefs.getString("tree", null);
        return t == null ? null : Uri.parse(t);
    }

    void pickGps() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        try {
            startActivityForResult(i, REQ_TREE);
            toast("Scegli la memoria del GPS (es. GARMIN) e premi \"Usa questa cartella\"");
        } catch (Exception e) {
            toast("Selezione cartelle non disponibile su questo telefono");
        }
    }

    void checkGps() {
        Uri t = tree();
        boolean ok = false;
        if (t != null) {
            String root = DocumentsContract.getTreeDocumentId(t);
            String name = docName(t, root);
            ok = name != null && children(t, root);
            if (ok && gpsName.isEmpty()) gpsName = name;
        }
        boolean was = connected;
        connected = ok;
        if (ok && !was) toast("GPS collegato");
        if (ok && pending().length > 0) flushPending();
        pushStatus();
    }

    File pendingDir() {
        File d = new File(getFilesDir(), "pending");
        if (!d.exists()) d.mkdirs();
        return d;
    }

    File[] pending() {
        File[] f = pendingDir().listFiles();
        return f == null ? new File[0] : f;
    }

    void queue(String name, byte[] data) throws Exception {
        String safe = name.replaceAll("[\\\\/:*?\"<>|]", "_");
        try (OutputStream os = new FileOutputStream(new File(pendingDir(), safe))) {
            os.write(data);
        }
    }

    void flushPending() {
        Uri t = tree();
        if (t == null) return;
        int n = 0;
        String err = null;
        try {
            String dir = gpxDir(t);
            for (File f : pending()) {
                byte[] data;
                try (InputStream in = new FileInputStream(f)) {
                    data = readAll(in);
                }
                writeFile(t, dir, f.getName(), data);
                f.delete();
                n++;
            }
        } catch (Exception e) {
            err = e.getMessage();
        }
        if (n > 0) toast("✓ " + n + (n == 1 ? " file copiato" : " file copiati") + " in Garmin/GPX. Ora puoi scollegare il GPS.");
        if (err != null && n == 0) toast("Copia non riuscita: " + err);
    }

    // trova (o crea) la cartella Garmin/GPX partendo dalla cartella scelta
    String gpxDir(Uri t) throws Exception {
        String root = DocumentsContract.getTreeDocumentId(t);
        String rootName = docName(t, root);
        if ("GPX".equalsIgnoreCase(rootName)) return root;
        if ("Garmin".equalsIgnoreCase(rootName)) return childDir(t, root, "GPX");
        return childDir(t, childDir(t, root, "Garmin"), "GPX");
    }

    String childDir(Uri t, String parent, String name) throws Exception {
        String id = findChild(t, parent, name);
        if (id != null) return id;
        Uri u = DocumentsContract.createDocument(getContentResolver(),
                DocumentsContract.buildDocumentUriUsingTree(t, parent),
                DocumentsContract.Document.MIME_TYPE_DIR, name);
        if (u == null) throw new Exception("non riesco a creare la cartella " + name);
        return DocumentsContract.getDocumentId(u);
    }

    void writeFile(Uri t, String dir, String name, byte[] data) throws Exception {
        ContentResolver cr = getContentResolver();
        String id = findChild(t, dir, name);
        Uri u = id != null ? DocumentsContract.buildDocumentUriUsingTree(t, id)
                : DocumentsContract.createDocument(cr, DocumentsContract.buildDocumentUriUsingTree(t, dir),
                "application/octet-stream", name);
        if (u == null) throw new Exception("non riesco a creare " + name);
        OutputStream os;
        try {
            os = cr.openOutputStream(u, "wt");
        } catch (Exception e) {
            os = cr.openOutputStream(u, "w");
        }
        if (os == null) throw new Exception("GPS non scrivibile");
        try {
            os.write(data);
            os.flush();
        } finally {
            os.close();
        }
    }

    String findChild(Uri t, String parent, String name) {
        Uri ch = DocumentsContract.buildChildDocumentsUriUsingTree(t, parent);
        try (Cursor c = getContentResolver().query(ch, new String[]{
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME}, null, null, null)) {
            if (c == null) return null;
            while (c.moveToNext()) {
                if (name.equalsIgnoreCase(c.getString(1))) return c.getString(0);
            }
        } catch (Exception ignored) { }
        return null;
    }

    boolean children(Uri t, String parent) {
        Uri ch = DocumentsContract.buildChildDocumentsUriUsingTree(t, parent);
        try (Cursor c = getContentResolver().query(ch, new String[]{
                DocumentsContract.Document.COLUMN_DOCUMENT_ID}, null, null, null)) {
            return c != null;
        } catch (Exception e) {
            return false;
        }
    }

    String docName(Uri t, String id) {
        try (Cursor c = getContentResolver().query(DocumentsContract.buildDocumentUriUsingTree(t, id),
                new String[]{DocumentsContract.Document.COLUMN_DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst()) return c.getString(0);
        } catch (Exception ignored) { }
        return null;
    }

    void pushStatus() {
        if (web == null) return;
        try {
            JSONObject o = new JSONObject();
            o.put("tree", tree() != null);
            o.put("connected", connected);
            o.put("name", gpsName);
            o.put("pending", pending().length);
            String s = o.toString();
            if (s.equals(lastStatus)) return;
            lastStatus = s;
            web.evaluateJavascript("window.__gps&&window.__gps(" + s + ")", null);
        } catch (Exception ignored) { }
    }

    // ---------- utilità ----------
    String displayName(Uri uri) {
        try (Cursor c = getContentResolver().query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst()) return c.getString(0);
        } catch (Exception ignored) { }
        return uri.getLastPathSegment();
    }

    static byte[] readAll(InputStream in) throws Exception {
        if (in == null) throw new Exception("file vuoto");
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        byte[] b = new byte[8192];
        int r;
        while ((r = in.read(b)) > 0) bo.write(b, 0, r);
        return bo.toByteArray();
    }

    String readAsset(String name) {
        try (InputStream in = getAssets().open(name)) {
            return new String(readAll(in), StandardCharsets.UTF_8);
        } catch (Exception e) {
            return "";
        }
    }

    void toast(final String msg) {
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                Toast.makeText(MainActivity.this, msg, Toast.LENGTH_LONG).show();
            }
        });
    }

    void onUi(Runnable r) {
        runOnUiThread(r);
    }

    // ---------- funzioni chiamate dalla pagina ----------
    class Bridge {
        @JavascriptInterface
        public void sendToGps(final String name, final String content) {
            try {
                queue(name, content.getBytes(StandardCharsets.UTF_8));
            } catch (Exception e) {
                toast("Errore: " + e.getMessage());
                return;
            }
            onUi(new Runnable() {
                @Override
                public void run() {
                    if (tree() == null) {
                        toast("Collega il GPS e sceglilo una volta sola");
                        pickGps();
                        return;
                    }
                    checkGps();
                    if (!connected) toast("GPS non collegato: attaccalo e copio " + name + " da solo");
                }
            });
        }

        @JavascriptInterface
        public void saveFile(String name, String content) {
            try {
                String low = name.toLowerCase();
                ContentValues cv = new ContentValues();
                cv.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
                cv.put(MediaStore.MediaColumns.MIME_TYPE, low.endsWith(".kml")
                        ? "application/vnd.google-earth.kml+xml" : "application/gpx+xml");
                cv.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/Coordinate");
                Uri u = getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
                if (u == null) throw new Exception("archivio non disponibile");
                try (OutputStream os = getContentResolver().openOutputStream(u)) {
                    if (os == null) throw new Exception("archivio non scrivibile");
                    os.write(content.getBytes(StandardCharsets.UTF_8));
                }
                toast("Salvato in Download/Coordinate/" + name);
            } catch (Exception e) {
                toast("Salvataggio non riuscito: " + e.getMessage());
            }
        }

        @JavascriptInterface
        public void shareFiles(String json) {
            try {
                JSONArray arr = new JSONArray(json);
                File dir = FilesProvider.dir(MainActivity.this);
                File[] old = dir.listFiles();
                if (old != null) for (File f : old) f.delete();
                final ArrayList<Uri> uris = new ArrayList<>();
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject o = arr.getJSONObject(i);
                    String name = new File(o.getString("name")).getName();
                    try (OutputStream os = new FileOutputStream(new File(dir, name))) {
                        os.write(o.getString("text").getBytes(StandardCharsets.UTF_8));
                    }
                    uris.add(Uri.parse("content://" + FilesProvider.AUTHORITY + "/" + Uri.encode(name)));
                }
                if (uris.isEmpty()) return;
                onUi(new Runnable() {
                    @Override
                    public void run() {
                        Intent send;
                        if (uris.size() == 1) {
                            send = new Intent(Intent.ACTION_SEND);
                            send.putExtra(Intent.EXTRA_STREAM, uris.get(0));
                        } else {
                            send = new Intent(Intent.ACTION_SEND_MULTIPLE);
                            send.putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris);
                        }
                        send.setType("*/*");
                        ClipData clip = ClipData.newRawUri("coordinate", uris.get(0));
                        for (int i = 1; i < uris.size(); i++) clip.addItem(new ClipData.Item(uris.get(i)));
                        send.setClipData(clip);
                        send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                        try {
                            startActivity(Intent.createChooser(send, "Condividi coordinate"));
                        } catch (Exception e) {
                            toast("Nessuna app per condividere");
                        }
                    }
                });
            } catch (Exception e) {
                toast("Condivisione non riuscita: " + e.getMessage());
            }
        }

        @JavascriptInterface
        public void pickGps() {
            onUi(new Runnable() {
                @Override
                public void run() {
                    MainActivity.this.pickGps();
                }
            });
        }

        @JavascriptInterface
        public String status() {
            try {
                JSONObject o = new JSONObject();
                o.put("tree", tree() != null);
                o.put("connected", connected);
                o.put("name", gpsName);
                o.put("pending", pending().length);
                return o.toString();
            } catch (Exception e) {
                return "{}";
            }
        }
    }
}
