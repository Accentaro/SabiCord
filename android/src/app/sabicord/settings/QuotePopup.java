package app.sabicord.settings;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ContentValues;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Rect;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.util.Base64;
import android.view.MotionEvent;
import android.view.View;
import android.webkit.*;
import android.widget.Toast;
import app.sabicord.bridge.*;
import app.sabicord.plugins.PluginRuntime;
import app.sabicord.plugins.PluginRepository;
import org.json.*;
import java.io.*;
import java.lang.ref.WeakReference;
import java.nio.file.Files;
import java.util.function.Supplier;

public final class QuotePopup {
    private static final String ORIGIN = "https://quoter.invalid/";
    private final NodeTree tree;
    private final int text, uri;
    private final Supplier<HostViews> host;
    private final PluginRuntime runtime;
    private final Handler main = new Handler(Looper.getMainLooper());
    private WeakReference<Activity> activity = new WeakReference<>(null);
    private String messageId;
    private NodeTree.Node pressedRow, pressedContent;
    private android.app.Dialog dialog;
    private final Supplier<app.sabicord.theme.CompiledTheme> theme;

    public QuotePopup(NodeTree tree, PropTable props, Supplier<HostViews> host, PluginRuntime runtime, Supplier<app.sabicord.theme.CompiledTheme> theme) {
        this.theme = theme;
        this.tree = tree; this.host = host; this.runtime = runtime;
        text = props.id("text"); uri = props.id("uri");
    }

    private NodeTree.Node part(NodeTree.Node node, String prefix) {
        if (node == null) return null;
        if (node.semanticId != null && node.semanticId.startsWith(prefix)) return node;
        for (int child : node.children) {
            NodeTree.Node found = part(tree.get(child), prefix);
            if (found != null) return found;
        }
        return null;
    }

    private NodeTree.Node touchedContent(NodeTree.Node node, HostViews views, Rect bounds, int x, int y) {
        if (node == null) return null;
        if (node.semanticId != null && node.semanticId.startsWith("message.content:")) {
            View view = views.get(node.id);
            if (view != null && view.getGlobalVisibleRect(bounds) && bounds.contains(x, y)) return node;
        }
        for (int child : node.children) {
            NodeTree.Node match = touchedContent(tree.get(child), views, bounds, x, y);
            if (match != null) return match;
        }
        return null;
    }

    public void touch(Activity owner, MotionEvent event) {
        HostViews views = host.get();
        if (views == null) return;
        synchronized (tree) {
            if (!tree.find("message.actions.root").isEmpty()) return;
            messageId = null;
            pressedContent = pressedRow = null;
            Rect bounds = new Rect();
            for (NodeTree.Node row : tree.find("message-row")) {
                View view = views.get(row.id);
                if (view == null || !view.getGlobalVisibleRect(bounds) ||
                    !bounds.contains((int)event.getRawX(), (int)event.getRawY())) continue;
                NodeTree.Node target = touchedContent(row, views, bounds, (int)event.getRawX(), (int)event.getRawY());
                if (target == null && pressedRow != null) continue;
                NodeTree.Node anchor = target != null ? target : part(row, "message.content:");
                if (anchor == null) continue;
                pressedContent = anchor;
                pressedRow = row;
                messageId = anchor.semanticId.substring(anchor.semanticId.indexOf(':') + 1);
                activity = new WeakReference<>(owner);
                if (target != null) break;
            }
        }
    }

    private String value(NodeTree.Node node, int key) {
        if (node == null) return "";
        String direct = node.string(key);
        if (direct != null && !direct.isEmpty()) return direct;
        StringBuilder result = new StringBuilder();
        for (int child : node.children) {
            String line = value(tree.get(child), key);
            if (!line.isEmpty()) { if (result.length() > 0) result.append('\n'); result.append(line); }
        }
        return result.toString();
    }

    private String displayed(NodeTree.Node node) {
        if (node == null) return "";
        View view = host.get().get(node.id);
        if (view instanceof android.widget.TextView)
            return ((android.widget.TextView)view).getText().toString();
        StringBuilder result = new StringBuilder();
        for (int child : node.children) {
            String line = displayed(tree.get(child));
            if (!line.isEmpty()) {
                if (result.length() != 0) result.append('\n');
                result.append(line);
            }
        }
        return result.length() == 0 ? value(node,text) : result.toString();
    }

    private JSONObject replyPreview(NodeTree.Node node) throws JSONException {
        if (node == null) return null;
        View view = host.get().get(node.id);
        CharSequence label = view == null ? null : view.getContentDescription();
        if (view != null && view.isClickable() && label != null) {
            // Phoenix labels the reply button with the localized role, author and snippet.
            // Match its rendered children so commas in names or messages remain intact.
            java.util.List<String> fields = new java.util.ArrayList<>();
            collectText(view, fields);
            for (String author : fields) for (String body : fields) {
                if (fields.size() >= 2 && label.toString().endsWith(", " + author + ", " + body)) {
                    JSONObject user = new JSONObject().put("global_name",author).put("username",author);
                    NodeTree.Node image = firstImage(node);
                    if (image != null) user.put("avatarUrl",image.string(uri));
                    return new JSONObject().put("content",body).put("author",user);
                }
            }
        }
        for (int child : node.children) {
            JSONObject reply = replyPreview(tree.get(child));
            if (reply != null) return reply;
        }
        return null;
    }

    private NodeTree.Node firstImage(NodeTree.Node node) {
        if (node == null) return null;
        String url = node.string(uri);
        if (url != null && url.startsWith("https://")) return node;
        for (int child : node.children) {
            NodeTree.Node image = firstImage(tree.get(child));
            if (image != null) return image;
        }
        return null;
    }

    private static void collectText(View view, java.util.List<String> fields) {
        if (view instanceof android.widget.TextView) {
            String value = ((android.widget.TextView)view).getText().toString();
            if (!value.isEmpty()) fields.add(value);
        } else if (view instanceof android.view.ViewGroup) {
            android.view.ViewGroup group = (android.view.ViewGroup)view;
            for (int i = 0; i < group.getChildCount(); i++) collectText(group.getChildAt(i), fields);
        }
    }

    private static void putTimestamp(JSONObject message, String id) throws JSONException {
        if (id == null || !id.matches("[0-9]{15,19}")) return;
        long millis = (Long.parseUnsignedLong(id) >>> 22) + 1420070400000L;
        message.put("timestamp",millis);
    }

    private JSONObject selected() throws JSONException {
        synchronized (tree) {
            if (messageId == null || tree.find("message.actions.root").isEmpty()) return null;
            NodeTree.Node content = pressedContent;
            if (content == null) return null;
            String body = displayed(content);
            String name = displayed(part(pressedRow, "message.author:" + messageId));
            if (body.isEmpty()) return null;
            NodeTree.Node avatar = part(pressedRow, "message.avatar:" + messageId);
            String url = value(avatar, uri);
            JSONObject author = new JSONObject().put("global_name", name).put("username", name);
            View image = avatar == null ? null : host.get().get(avatar.id);
            if (image != null && image.getWidth() > 0 && image.getHeight() > 0) {
                Bitmap bitmap = Bitmap.createBitmap(128,128,Bitmap.Config.ARGB_8888);
                Canvas canvas = new Canvas(bitmap);
                canvas.scale(128f/image.getWidth(),128f/image.getHeight());
                if (android.os.Build.VERSION.SDK_INT >= 26 && image.isHardwareAccelerated()) {
                    // Hardware-backed avatar bitmaps cannot be drawn into a software Canvas.
                } else {
                    image.draw(canvas);
                ByteArrayOutputStream output = new ByteArrayOutputStream();
                bitmap.compress(Bitmap.CompressFormat.PNG,100,output);
                url = "data:image/png;base64," + Base64.encodeToString(output.toByteArray(),Base64.NO_WRAP);
                }
            }
            if (url.startsWith("https://") || url.startsWith("data:image/png;")) author.put("avatarUrl",url);
            JSONObject message = new JSONObject().put("id", messageId).put("content",body).put("author",author);
            putTimestamp(message,messageId);
            JSONObject reply = replyPreview(pressedRow);
            if (reply != null) message.put("referenced_message",reply);
            return message;
        }
    }

    public String selectedMessageId() {
        synchronized (tree) {
            return tree.find("message.actions.root").isEmpty() ? null : messageId;
        }
    }

    public void clearSelection() {
        synchronized (tree) {
            messageId = null;
            pressedContent = pressedRow = null;
        }
    }

    public void close() { main.post(() -> { if (dialog != null) dialog.dismiss(); }); }

    public void open(PluginRepository.Plugin plugin, JSONObject settings, int callback) {
        main.post(() -> {
            Activity owner = activity.get();
            if (owner == null || owner.isDestroyed() || owner.isFinishing()) { android.util.Log.i("QuoterTest","activity unavailable"); runtime.callback(callback,"{}",null); return; }
            try {
                JSONObject message = selected();
                if (message == null) throw new IOException("Could not read the pressed message.");
                String script = new String(Files.readAllBytes(new File(plugin.directory,"assets/preview.js").toPath()), java.nio.charset.StandardCharsets.UTF_8);
                JSONObject input = new JSONObject().put("message",message).put("settings",settings);
                show(owner,script,input,callback);
            } catch (Exception e) {
                android.util.Log.i("QuoterTest","preview failed: "+e.getClass().getSimpleName()+" at "+java.util.Arrays.toString(e.getStackTrace())+" selection="+(messageId!=null));
                Toast.makeText(owner,"Could not open the selected quote.",Toast.LENGTH_LONG).show();
                runtime.callback(callback,"{}",null);
            }
        });
    }

    private void show(Activity owner,String script,JSONObject input,int callback) throws JSONException {
        if (dialog != null) dialog.dismiss();
        Ui ui = new Ui(owner,theme.get());
        JSONObject settings = input.getJSONObject("settings");
        if ("Made with Valenced".equals(settings.optString("watermark"))) settings.put("watermark","");
        android.app.Dialog sheet = new android.app.Dialog(owner);
        sheet.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);
        sheet.setCanceledOnTouchOutside(true);
        android.widget.ScrollView scroll = new android.widget.ScrollView(owner);
        scroll.setFillViewport(false);
        android.widget.LinearLayout panel = new android.widget.LinearLayout(owner);
        panel.setOrientation(1);
        panel.setPadding(ui.dp(20),ui.dp(20),ui.dp(20),ui.dp(18));
        scroll.setBackground(ui.rounded(ui.page,18));
        scroll.setClipToOutline(true);
        scroll.addView(panel);
        android.widget.TextView title = ui.text("Create Quote",20,ui.bold,ui.strong);
        title.setGravity(17); panel.addView(title);
        android.widget.TextView subtitle = ui.text("Preview generated from selected message",14,ui.regular,ui.muted);
        subtitle.setGravity(17); panel.addView(subtitle,ui.fill(6));
        WebView web = new WebView(owner);
        web.setBackgroundColor(0xff161619);
        web.setBackground(ui.rounded(0xff161619,12)); web.setClipToOutline(true);
        web.getSettings().setAllowFileAccess(false); web.getSettings().setAllowContentAccess(false);
        web.getSettings().setJavaScriptEnabled(true);
        web.setWebViewClient(new WebViewClient(){
            @Override public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                String url = request.getUrl().toString();
                for (String name : new String[]{"ggsans-Normal.ttf","ggsans-Semibold.ttf"}) {
                    if (url.equals(ORIGIN + "fonts/" + name)) {
                        try {
                            return new WebResourceResponse("font/ttf",null,200,"OK",
                                    java.util.Collections.singletonMap("Access-Control-Allow-Origin","*"),
                                    owner.getAssets().open("fonts/" + name));
                        } catch (IOException missing) { return null; }
                    }
                }
                return null;
            }
            @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) { return true; }
        });
        int width = Math.min(owner.getResources().getDisplayMetrics().widthPixels-ui.dp(40),ui.dp(420));
        android.widget.LinearLayout.LayoutParams preview = ui.fill(18);
        preview.height=(width-ui.dp(40))/2;
        panel.addView(web,preview);
        android.widget.TextView send=ui.text("Send",16,ui.bold,ui.onBrand);
        send.setGravity(17); send.setBackground(ui.rounded(ui.brand,8)); send.setEnabled(false);
        android.widget.TextView export=ui.text("Export",16,ui.medium,ui.strong);
        export.setGravity(17); export.setBackground(ui.outlined(ui.card,ui.border,8)); export.setEnabled(false);
        Runnable render=()->{export.setEnabled(false);send.setEnabled(false); send.setAlpha(.5f); web.evaluateJavascript("window.renderQuote && renderQuote("+settings+")",null);};
        android.widget.LinearLayout group=new android.widget.LinearLayout(owner);
        group.setOrientation(1); group.setBackground(ui.rounded(ui.card,10));panel.addView(group,ui.fill(8));
        android.widget.EditText watermark=new android.widget.EditText(owner);
        watermark.setHint("Insert watermark here");
        watermark.setHintTextColor(ui.muted);
        watermark.setSingleLine(true); watermark.setTypeface(ui.regular);watermark.setTextColor(ui.strong);
        watermark.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(32)});
        watermark.setPadding(ui.dp(12),ui.dp(10),ui.dp(12),ui.dp(10));
        watermark.setBackground(ui.outlined(ui.page,ui.border,8)); watermark.setText(settings.optString("watermark"));
        Runnable visibility=()->{int v=settings.optBoolean("showWatermark")?View.VISIBLE:View.GONE;watermark.setVisibility(v);};
        for(String[] spec:new String[][]{{"quotationMarks","Quotation marks"},{"allowReplies","Include reply"},{"grayscale","Grayscale"},{"showWatermark","Show Watermark"}}){
            String key=spec[0];
            if(key.equals("allowReplies")&&!input.getJSONObject("message").has("referenced_message"))continue;
            android.widget.LinearLayout row=new android.widget.LinearLayout(owner);
            row.setGravity(android.view.Gravity.CENTER_VERTICAL);row.setPadding(ui.dp(12),0,ui.dp(12),0);
            row.addView(ui.text(spec[1],16,ui.medium,ui.strong),new android.widget.LinearLayout.LayoutParams(0,-2,1));
            android.widget.Switch toggle=ui.toggle(settings.optBoolean(key));toggle.setContentDescription(spec[1]);row.addView(toggle);
            if(group.getChildCount()>0){View divider=new View(owner);divider.setBackgroundColor(ui.border);group.addView(divider,-1,1);}
            group.addView(row,-1,ui.dp(50));ui.pressable(row,toggle::toggle);
            toggle.setOnCheckedChangeListener((v,on)->{try{settings.put(key,on);}catch(JSONException e){throw new IllegalStateException(e);}visibility.run();render.run();});
        }
        panel.addView(watermark,ui.fill(10));visibility.run();
        watermark.addTextChangedListener(new android.text.TextWatcher(){
            public void beforeTextChanged(CharSequence s,int st,int c,int a){}
            public void onTextChanged(CharSequence s,int st,int before,int count){
                try{settings.put("watermark",s.toString());}catch(JSONException e){throw new IllegalStateException(e);}
                send.setEnabled(false);main.removeCallbacks(render);main.postDelayed(render,350);
            }
            public void afterTextChanged(android.text.Editable e){}
        });
        android.widget.LinearLayout.LayoutParams btn=ui.fill(14);btn.height=ui.dp(46);
        android.widget.LinearLayout actions = new android.widget.LinearLayout(owner);
        panel.addView(actions,btn);
        actions.addView(send,new android.widget.LinearLayout.LayoutParams(0,-1,1));
        android.widget.LinearLayout.LayoutParams second = new android.widget.LinearLayout.LayoutParams(0,-1,1);
        second.leftMargin=ui.dp(8); actions.addView(export,second);
        ui.pressable(export, () -> {
            export.setEnabled(false);
            web.evaluateJavascript("quoteAttachment()", json -> {
                if (!sheet.isShowing()) return;
                try {
                    JSONObject file = new JSONObject(json);
                    writeImage(owner, file, true);
                    Toast.makeText(owner,"Saved to Downloads/Quoter",Toast.LENGTH_SHORT).show();
                } catch (Exception error) {
                    Toast.makeText(owner,"Could not export the quote.",Toast.LENGTH_LONG).show();
                } finally { export.setEnabled(true); }
            });
        });
        ui.pressable(send,()->{send.setEnabled(false);web.evaluateJavascript("quoteAttachment()",json->{
            if(!sheet.isShowing())return;
            try{sendQuote(owner,sheet,send,new JSONObject(json));}catch(Exception e){send.setEnabled(true);Toast.makeText(owner,"Could not open the attachment.",Toast.LENGTH_LONG).show();}
        });});
        web.setWebChromeClient(new WebChromeClient(){@Override public void onReceivedTitle(WebView v,String title){
            boolean ready="Ready".equals(title);export.setEnabled(ready);export.setAlpha(ready?1f:.5f);send.setEnabled(ready);send.setAlpha(ready?1f:.5f);
        }});
        sheet.setContentView(scroll);sheet.setOnDismissListener(d->{main.removeCallbacks(render);dialog=null;runtime.callback(callback,settings.toString(),null);panel.removeView(web);web.destroy();});
        panel.setFocusableInTouchMode(true);panel.requestFocus();
        dialog=sheet;sheet.show();sheet.getWindow().setBackgroundDrawableResource(android.R.color.transparent);
        sheet.getWindow().setLayout(width,-2);
        String html="<meta name='viewport' content='width=device-width,initial-scale=1'><style>*{box-sizing:border-box}body{margin:0;background:#161619;color:white;font:14px sans-serif}img{position:absolute;width:100%;height:100%;object-fit:contain}div{position:absolute;bottom:6px;left:6px}</style><body><script>const quoteInput="+input.toString().replace("<","\\u003c")+";"+script.replace("file:///android_asset/fonts/",ORIGIN+"fonts/").replaceAll("(?i)</script","<\\\\/script")+"</script>";
        web.loadDataWithBaseURL(ORIGIN,html,"text/html","UTF-8",null);
    }
    private View control(String id) {
        synchronized (tree) {
            for (NodeTree.Node node : tree.find(id)) {
                View view = host.get().get(node.id);
                if (view != null && view.isShown()) return view;
            }
            return null;
        }
    }

    private static View filesButton(View view) {
        if (view == null || !view.isShown()) return null;
        if (view.isClickable() && "Files".contentEquals(view.getContentDescription() == null ? "" : view.getContentDescription())) return view;
        if (view instanceof android.view.ViewGroup) {
            android.view.ViewGroup group = (android.view.ViewGroup)view;
            for (int i = 0; i < group.getChildCount(); i++) {
                View match = filesButton(group.getChildAt(i));
                if (match != null) return match;
            }
        }
        return null;
    }

    private static boolean hasFilename(View view, String filename) {
        CharSequence label = view.getContentDescription();
        if (label != null && label.toString().endsWith(filename)) return true;
        if (view instanceof android.view.ViewGroup) {
            android.view.ViewGroup group = (android.view.ViewGroup)view;
            for (int i = 0; i < group.getChildCount(); i++)
                if (hasFilename(group.getChildAt(i), filename)) return true;
        }
        return false;
    }

    private Uri writeImage(Activity owner, JSONObject file, boolean export) throws Exception {
        String data = file.getString("dataUrl");
        String mime = data.startsWith("data:image/png;base64,") ? "image/png" : data.startsWith("data:image/gif;base64,") ? "image/gif" : null;
        if (mime == null) throw new IOException("Invalid quote image");
        String filename = export ? new File(file.getString("filename")).getName() : "Quote-" + java.util.UUID.randomUUID() + (mime.endsWith("gif") ? ".gif" : ".png");
        ContentValues values = new ContentValues();
        values.put("_display_name",filename);
        values.put("mime_type",mime);
        values.put("is_pending",1);
        if (export) values.put("relative_path", android.os.Environment.DIRECTORY_DOWNLOADS + "/Quoter");
        Uri item = owner.getContentResolver().insert(export ? MediaStore.Downloads.EXTERNAL_CONTENT_URI :
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values);
        if (item == null) throw new IOException("Could not prepare quote");
        try (OutputStream out = owner.getContentResolver().openOutputStream(item)) {
            if (out == null) throw new IOException("Image unavailable");
            out.write(Base64.decode(data.substring(data.indexOf(',')+1),Base64.DEFAULT));
        } catch (Exception e) {
            owner.getContentResolver().delete(item,null,null);
            throw e;
        }

        values.clear();
        values.put("is_pending", 0);
        owner.getContentResolver().update(item, values, null, null);

        return item;
    }

    private void sendQuote(Activity owner, android.app.Dialog sheet, View send, JSONObject file) throws Exception {
        View composer = control("composer");
        if (composer == null || control("send") != null || control("composer.context.cancel") != null) {
            send.setEnabled(true);
            Toast.makeText(owner, "Finish the current draft before sending a quote.", Toast.LENGTH_LONG).show();
            return;
        }
        Uri item = writeImage(owner,file,false);
        String mime = owner.getContentResolver().getType(item);
        String filename;
        try (android.database.Cursor cursor = owner.getContentResolver().query(item,new String[]{"_display_name"},null,null,null)) {
            if (cursor == null || !cursor.moveToFirst()) throw new IOException("Quote unavailable");
            filename = cursor.getString(0);
        }

        // Supply our own generated image to Phoenix's normal media-picker request.
        android.app.Instrumentation instrumentation = (android.app.Instrumentation)
                de.robv.android.xposed.XposedHelpers.getObjectField(owner, "mInstrumentation");
        class Upload extends android.app.Instrumentation.ActivityMonitor implements Runnable {
            final long deadline = android.os.SystemClock.uptimeMillis() + 8000;
            android.graphics.drawable.BitmapDrawable cover;
            final View backdrop = owner.getWindow().getDecorView();
            boolean submitted;
            int step;
            boolean watching, picked;
            @Override public android.app.Instrumentation.ActivityResult onStartActivity(Intent intent) {
                String action = intent.getAction();
                if (!watching || picked || !("android.provider.action.PICK_IMAGES".equals(action)
                        || Intent.ACTION_OPEN_DOCUMENT.equals(action) || Intent.ACTION_GET_CONTENT.equals(action)
                        || "androidx.activity.result.contract.action.PICK_IMAGES".equals(action)
                        || "com.google.android.gms.provider.action.PICK_IMAGES".equals(action))) return null;
                picked = true;
                Intent result = new Intent().setDataAndType(item, mime);
                result.setClipData(ClipData.newRawUri("Quote", item));
                return new android.app.Instrumentation.ActivityResult(Activity.RESULT_OK, result);
            }
            void stop() {
                main.removeCallbacks(this);
                if (watching) { instrumentation.removeMonitor(this); watching = false; }
            }
            void finish(boolean submitted) {
                stop();
                if (!picked) owner.getContentResolver().delete(item,null,null);
                if (submitted) {
                    // The native uploader can still read its own pending item for retries.
                    // MediaStore hides it from the gallery and expires it automatically.
                    ContentValues pending = new ContentValues();
                    pending.put("is_pending", 1);
                    owner.getContentResolver().update(item, pending, null, null);
                }
                if (cover != null) backdrop.getOverlay().remove(cover);
                sheet.dismiss();
                if (!submitted) Toast.makeText(owner, picked ? "Check the attachment in the current chat." :
                        "Could not attach the quote in this chat.", Toast.LENGTH_LONG).show();
            }
            @Override public void run() {
                if (!sheet.isShowing() || owner.isFinishing() || owner.isDestroyed() ||
                        control("composer") != composer || android.os.SystemClock.uptimeMillis() > deadline) { finish(false); return; }
                if (step == 0 && control("message.actions.root") == null) {
                    View attach = control("composer.attachments");
                    if (attach != null) {
                        step = -1;
                        Bitmap snapshot = Bitmap.createBitmap(backdrop.getWidth(),backdrop.getHeight(),Bitmap.Config.ARGB_8888);
                        android.view.PixelCopy.request(owner.getWindow(), snapshot, status -> {
                            if (!sheet.isShowing() || status != android.view.PixelCopy.SUCCESS) { finish(false); return; }
                            cover = new android.graphics.drawable.BitmapDrawable(owner.getResources(),snapshot);
                            cover.setBounds(0,0,backdrop.getWidth(),backdrop.getHeight());
                            backdrop.getOverlay().add(cover);
                            step = 1;
                            attach.performClick();
                            main.post(this);
                        }, main);
                        return;
                    }
                } else if (step == 1) {
                    View browse = control("mk-browse");
                    if (browse == null) browse = filesButton(control("mk-bar"));
                    if (browse != null) {
                        step++; watching = true; instrumentation.addMonitor(this); browse.performClick();
                    }
                } else if (step == 2 && picked) {
                    View submit = control("send");
                    if (submit != null && hasFilename(owner.getWindow().getDecorView(), filename)) {
                        submitted = submit.performClick();
                        step = 3;
                        if (control("mk-layer") != null) owner.onBackPressed();
                    }
                }
                if (step == 3 && control("mk-layer") == null) {
                    finish(submitted); return;
                }
                main.postDelayed(this, 60);
            }
        }
        sheet.setCancelable(false);
        send.setEnabled(false);
        owner.onBackPressed();
        main.post(new Upload());
    }
}
