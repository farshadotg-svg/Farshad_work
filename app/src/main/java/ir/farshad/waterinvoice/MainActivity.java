package ir.farshad.waterinvoice;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.database.Cursor;
import android.provider.ContactsContract;
import android.content.ContentValues;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Build;
import android.os.Environment;
import android.os.CancellationSignal;
import android.print.PrintAttributes;
import android.print.PrintDocumentAdapter;
import android.print.PrintManager;
import android.util.Base64;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.webkit.ValueCallback;
import android.provider.MediaStore;

import androidx.annotation.NonNull;
import androidx.fragment.app.FragmentActivity;
import androidx.biometric.BiometricManager;
import androidx.biometric.BiometricPrompt;
import androidx.core.content.ContextCompat;
import androidx.core.content.FileProvider;
import androidx.credentials.Credential;
import androidx.credentials.CredentialManager;
import androidx.credentials.CredentialManagerCallback;
import androidx.credentials.CustomCredential;
import androidx.credentials.GetCredentialRequest;
import androidx.credentials.GetCredentialResponse;
import androidx.credentials.exceptions.GetCredentialException;

import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption;
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential;
import com.google.firebase.auth.AuthCredential;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.GoogleAuthProvider;

import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

public class MainActivity extends FragmentActivity {
    private WebView webView;
    private CredentialManager credentialManager;
    private ValueCallback<Uri[]> pendingFileChooser;
    private static final int REQUEST_RESTORE_FILE = 4101;
    private static final int REQUEST_SAVE_FILE = 4102;
    private static final int REQUEST_INVOICE_CAMERA = 4103;
    private static final int REQUEST_INVOICE_GALLERY = 4104;
    private static final int REQUEST_PICK_CONTACT = 4105;
    private static final int REQUEST_VOICE = 4106;
    private Uri pendingCameraUri;
    private volatile String nextInvoicePickerMode = "";
    private byte[] pendingSaveBytes;
    private boolean appInitialized = false;
    private boolean needsUnlockOnResume = false;
    private android.speech.SpeechRecognizer speechRecognizer;
    private String lastVoicePartial = "";
    private int voiceSession = 0;
    // Continuous voice: one JS startVoice() is one session made of many
    // recognizer segments. Finalized segments accumulate in
    // voiceAccumulated; voiceCurrentPartial is the live segment only.
    // The session ends only on explicit stopVoice() (mic tap), an
    // unrecoverable error, or the idle/empty-restart guards below.
    private static final long VOICE_COMPLETE_SILENCE_MS = 8000L;
    private static final long VOICE_POSSIBLY_COMPLETE_SILENCE_MS = 6000L;
    private static final long VOICE_MINIMUM_LENGTH_MS = 15000L;
    private static final long VOICE_RESTART_DELAY_MS = 250L;
    private static final long VOICE_STOP_FLUSH_MS = 600L;
    private static final int VOICE_MAX_EMPTY_RESTARTS = 60;
    private static final long VOICE_MAX_IDLE_MS = 5L * 60L * 1000L;
    private final android.os.Handler voiceHandler =
            new android.os.Handler(android.os.Looper.getMainLooper());
    private boolean voiceActive = false;
    private boolean voiceStopRequested = false;
    private boolean voiceTerminalDelivered = true;
    private boolean voiceSegmentActive = false;
    private String voiceAccumulated = "";
    private String voiceCurrentPartial = "";
    private int voiceEmptyRestarts = 0;
    private long voiceLastTextAt = 0L;
    private Runnable voiceRestartRunnable;
    private Runnable voiceStopFallbackRunnable;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        credentialManager = CredentialManager.create(this);
        BackgroundSyncStore.enqueuePeriodic(this);
        ReminderReceiver.ensureChannel(this);
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
                != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS}, 4201);
        }
        initializeApp();
    }

    private void showNativeAppUnlock() {
        int authenticators = BiometricManager.Authenticators.BIOMETRIC_STRONG
                | BiometricManager.Authenticators.DEVICE_CREDENTIAL;
        BiometricManager manager = BiometricManager.from(this);
        int availability = manager.canAuthenticate(authenticators);
        if (availability != BiometricManager.BIOMETRIC_SUCCESS) {
            new android.app.AlertDialog.Builder(this)
                    .setTitle("قفل دفتر هوشمند فرشاد")
                    .setMessage("برای ورود، ابتدا در تنظیمات گوشی قفل صفحه (الگو، PIN یا رمز) و در صورت تمایل اثر انگشت را فعال کنید.")
                    .setCancelable(false)
                    .setPositiveButton("تلاش دوباره", (d, w) -> showNativeAppUnlock())
                    .setNegativeButton("خروج", (d, w) -> finish())
                    .show();
            return;
        }

        BiometricPrompt prompt = new BiometricPrompt(this,
                ContextCompat.getMainExecutor(this),
                new BiometricPrompt.AuthenticationCallback() {
                    @Override public void onAuthenticationSucceeded(
                            @NonNull BiometricPrompt.AuthenticationResult result) {
                        super.onAuthenticationSucceeded(result);
                        needsUnlockOnResume = false;
                        if (!appInitialized) initializeApp();
                    }

                    @Override public void onAuthenticationError(int errorCode,
                            @NonNull CharSequence errString) {
                        super.onAuthenticationError(errorCode, errString);
                        if (!isFinishing()) finish();
                    }
                });

        BiometricPrompt.PromptInfo promptInfo = new BiometricPrompt.PromptInfo.Builder()
                .setTitle("قفل دفتر هوشمند فرشاد")
                .setSubtitle("برای ورود، اثر انگشت یا الگو و رمز گوشی را تأیید کنید")
                .setAllowedAuthenticators(authenticators)
                .build();
        prompt.authenticate(promptInfo);
    }

    @Override protected void onResume() {
        super.onResume();
        notifyBackgroundSyncState();
        mergeWidgetPending();
    }

    private void notifyBackgroundSyncState() {
        if (webView == null) return;
        String state = BackgroundSyncStore.stateJson(this);
        webView.post(() -> webView.evaluateJavascript(
                "window.onBackgroundSyncState && window.onBackgroundSyncState("
                        + JSONObject.quote(state) + ");", null));
    }

    /** Merge widget tick operations into the app ledger and push goal/share to widget. */
    private void mergeWidgetPending() {
        if (webView == null) return;
        String script =
            "(function(){try{" +
            "if(!window.AndroidBridge||!AndroidBridge.getWidgetPending)return;" +
            "var ops=[];try{ops=JSON.parse(AndroidBridge.getWidgetPending()||'[]')}catch(e){}" +
            "if(ops.length&&typeof records!=='undefined'){" +
            " ops.forEach(function(op){" +
            "  if(!op.recordId)return;" +
            "  if(op.type==='remove'){records=records.filter(function(r){return r.id!==op.recordId})}" +
            "  else{var old=null,ix=records.findIndex(function(r){return r.id===op.recordId});records=records.filter(function(r){if(r.id===op.recordId){if(!old)old=r;return false}return true});" +
            "   var item={classification:(old&&old.classification)||'دسته‌بندی نشده',id:op.recordId,customer:op.customer||'',phone:(old&&old.phone)||'',count:(old&&old.count)||1,price:Number(op.price)||0,gross:(op.gross!=null?Number(op.gross)||0:Number(op.price)||0),grossPrice:(op.gross!=null?Number(op.gross)||0:Number(op.price)||0),waterCost:Number(op.waterCost)||0,source:op.source||'',date:op.dateIso||localISO(),description:op.description||'',paid:!!(old&&old.paid),ignored:!!(old&&old.ignored),createdAt:(old&&old.createdAt)||Date.now(),updatedAt:Date.now()};" +
            "   records.splice(ix>=0?Math.min(ix,records.length):records.length,0,item)}" +
            " });" +
            " if(typeof persist==='function')persist();else localStorage.setItem('waterServiceLedger_v1',JSON.stringify(records));" +
            " AndroidBridge.clearWidgetPending();" +
            " if(AndroidBridge.setLedgerMirror)AndroidBridge.setLedgerMirror(JSON.stringify(records));" +
            "}" +
            "var goal=(typeof dailyGoalVal==='function')?dailyGoalVal():0;" +
            "var pct=33.3333;try{var s=(typeof shareSetting==='function')?shareSetting():'1/3';" +
            " if(s.indexOf('pct:')===0)pct=Number(s.slice(4))||pct;" +
            " else if(s==='1/4')pct=25;else if(s==='1/2')pct=50;}catch(e){}" +
            "if(AndroidBridge.setWidgetState)AndroidBridge.setWidgetState(goal||0,pct);" +
            "if(AndroidBridge.setDailyGoalEnabled)AndroidBridge.setDailyGoalEnabled(!(typeof featDailyGoalOn==='function')||featDailyGoalOn());" +
            "if(AndroidBridge.setWidgetTiming&&typeof widgetTimingOn==='function')AndroidBridge.setWidgetTiming(widgetTimingOn(),widgetTimingHours());" +
            // Widget theme (v126 item 4): choice in localStorage
            // 'farshad-widget-theme' (app|light|dark, default app =
            // follow app), app theme in 'water-accounting-theme-mode'.
            // Re-pushed on every resume so follow-app stays in sync
            // even if the setting UI only writes localStorage.
            "if(AndroidBridge.setWidgetTheme){var wt='app',at='dark';" +
            " try{wt=localStorage.getItem('farshad-widget-theme')||'app'}catch(e){}" +
            " try{at=localStorage.getItem('water-accounting-theme-mode')||((document.body&&document.body.classList.contains('light'))?'light':'dark')}catch(e){}" +
            " AndroidBridge.setWidgetTheme(wt,at);}" +
            "}catch(e){}})();";
        webView.post(() -> webView.evaluateJavascript(script, null));
    }

    @Override protected void onUserLeaveHint() { super.onUserLeaveHint(); }

    private void initializeApp() {
        appInitialized = true;
        webView = new WebView(this);
        // Paint the app's dark base immediately while the welcome HTML is loading.
        webView.setBackgroundColor(android.graphics.Color.rgb(2, 5, 10));
        setContentView(webView);

        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setDatabaseEnabled(true);
        settings.setAllowFileAccess(true);
        settings.setJavaScriptCanOpenWindowsAutomatically(true);
        settings.setSupportMultipleWindows(false);

        webView.addJavascriptInterface(new AndroidBridge(), "AndroidBridge");
        webView.addJavascriptInterface(new GoogleAuthBridge(), "AndroidGoogleAuth");
        webView.setWebChromeClient(new WebChromeClient() {
            @Override public boolean onJsConfirm(WebView view, String url, String message, android.webkit.JsResult result) {
                android.widget.TextView title = new android.widget.TextView(MainActivity.this);
                title.setText("همگام‌سازی اطلاعات");
                title.setTextColor(android.graphics.Color.WHITE);
                title.setTextSize(18);
                title.setTypeface(null, android.graphics.Typeface.BOLD);
                title.setGravity(android.view.Gravity.RIGHT);
                title.setPadding(26, 24, 26, 8);

                android.widget.TextView body = new android.widget.TextView(MainActivity.this);
                body.setText(message == null ? "" : message);
                body.setTextColor(android.graphics.Color.rgb(220, 224, 233));
                body.setTextSize(15);
                body.setGravity(android.view.Gravity.RIGHT);
                body.setTextDirection(android.view.View.TEXT_DIRECTION_RTL);
                body.setLineSpacing(5, 1.0f);
                body.setPadding(26, 12, 26, 22);

                final android.app.AlertDialog dialog = new android.app.AlertDialog.Builder(MainActivity.this, android.R.style.Theme_Material_Dialog_Alert)
                        .setCustomTitle(title)
                        .setView(body)
                        .setPositiveButton("بازیابی از ابر", (d, which) -> result.confirm())
                        .setNegativeButton("نگه‌داشتن اطلاعات گوشی", (d, which) -> result.cancel())
                        .setOnCancelListener(d -> result.cancel())
                        .create();
                dialog.setOnShowListener(d -> {
                    android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
                    bg.setColor(android.graphics.Color.rgb(36, 27, 61));
                    bg.setCornerRadius(24 * getResources().getDisplayMetrics().density);
                    bg.setStroke((int)(1 * getResources().getDisplayMetrics().density), android.graphics.Color.argb(170, 232, 200, 122));
                    if (dialog.getWindow() != null) dialog.getWindow().setBackgroundDrawable(bg);
                    dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setTextColor(android.graphics.Color.rgb(242, 201, 76));
                    dialog.getButton(android.app.AlertDialog.BUTTON_NEGATIVE).setTextColor(android.graphics.Color.rgb(205, 211, 222));
                });
                dialog.show();
                return true;
            }

            @Override public boolean onShowFileChooser(WebView view, ValueCallback<Uri[]> callback, FileChooserParams params) {
                if (pendingFileChooser != null) pendingFileChooser.onReceiveValue(null);
                pendingFileChooser = callback;
                boolean wantsImage = false;
                String[] accepted = params.getAcceptTypes();
                if (accepted != null) {
                    for (String type : accepted) {
                        if (type != null && (type.toLowerCase().contains("image/") || type.trim().equals("*/*"))) {
                            wantsImage = true;
                            break;
                        }
                    }
                }
                String requestedPickerMode = nextInvoicePickerMode;
                nextInvoicePickerMode = "";
                boolean cameraRequested = "camera".equals(requestedPickerMode)
                        || (requestedPickerMode.isEmpty() && params.isCaptureEnabled());
                try {
                    if (wantsImage) {
                        if (cameraRequested) {
                            // The camera button explicitly requests the camera, independent of WebView capture hints.
                            launchInvoiceCamera();
                        } else {
                            // Go straight to the device Gallery app, never the
                            // "Complete action using Gallery/Photos" resolver.
                            launchInvoiceGallery(
                                    params.getMode() == FileChooserParams.MODE_OPEN_MULTIPLE);
                        }
                    } else {
                        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                        intent.addCategory(Intent.CATEGORY_OPENABLE);
                        intent.setType("*/*");
                        intent.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"application/json", "text/json", "application/octet-stream"});
                        startActivityForResult(intent, REQUEST_RESTORE_FILE);
                    }
                } catch (Exception e) {
                    pendingFileChooser = null;
                    callback.onReceiveValue(null);
                    android.widget.Toast.makeText(MainActivity.this, "بازکردن دوربین یا گالری ناموفق بود: " + e.getMessage(), android.widget.Toast.LENGTH_LONG).show();
                }
                return true;
            }
        });
        webView.setWebViewClient(new WebViewClient() {
            @Override public void onPageFinished(WebView view, String url) {
                super.onPageFinished(view, url);
                installNativeGoogleSignInOverride();
                notifyBackgroundSyncState();
                mergeWidgetPending();
            }
        });
        webView.loadUrl("file:///android_asset/index.html");
    }

    private void installNativeGoogleSignInOverride() {
        String script =
            "window.completeNativeGoogleSignIn = async function(idToken) {" +
            " const waitForFirebase = async () => {" +
            "  const deadline = Date.now() + 15000;" +
            "  while ((!window.firebase || !window.firebase.auth || !window.firebase.firestore || typeof window.fbAuth === 'undefined' || !window.fbAuth || typeof window.fbDb === 'undefined' || !window.fbDb) && Date.now() < deadline) {" +
            "   await new Promise(resolve => setTimeout(resolve, 250));" +
            "  }" +
            "  if (window.firebase && window.firebase.auth && window.firebase.firestore && (typeof window.fbAuth === 'undefined' || !window.fbAuth || typeof window.fbDb === 'undefined' || !window.fbDb)) {" +
            "   if (typeof initFirebase === 'function' && typeof DEFAULT_FIREBASE_CONFIG !== 'undefined') initFirebase(DEFAULT_FIREBASE_CONFIG);" +
            "  }" +
            "  if (!window.firebase || !window.firebase.auth || !window.firebase.firestore) throw new Error('کتابخانه Firebase بارگذاری نشد؛ اینترنت گوشی را بررسی کنید.');" +
            "  if (typeof window.fbAuth === 'undefined' || !window.fbAuth || typeof window.fbDb === 'undefined' || !window.fbDb) throw new Error('راه‌اندازی Firebase کامل نشد. برنامه را ببندید و دوباره باز کنید.');" +
            " };" +
            " await waitForFirebase();" +
            " const credential = firebase.auth.GoogleAuthProvider.credential(idToken);" +
            " await window.fbAuth.signInWithCredential(credential);" +
            " const u = window.fbAuth.currentUser;" +
            " if (!u) throw new Error('ورود انجام نشد.');" +
            " const ref = window.fbDb.collection('users').doc(u.uid);" +
            " const snap = await ref.get();" +
            " if (snap.exists) {" +
            "  const d = snap.data();" +
            "  const generation = d.backupManifest && d.backupManifest.generation || (Array.isArray(d.records) ? 'legacy' : null);" +
            "  if (await window.appConfirm('برای این حساب پشتیبان ابری پیدا شد. اطلاعات ابری جایگزین اطلاعات فعلی این گوشی شود؟\\nتأیید = بازیابی از ابر\\nلغو = بارگذاری اطلاعات این گوشی در ابر')) {" +
            "   setCloudStatus('در حال دریافت و بررسی پشتیبان ابری...');" +
            "   const cloudData = await cloudDownloadSnapshot(u.uid, d);" +
            "   await cloudApplySnapshot(cloudData); cloudWarnRestoreNotes(cloudData);" +
            "   localStorage.setItem(cloudSeenKey(u.uid), generation || '');" +
            "   setCloudStatus('بازیابی کامل شد؛ داده‌ها و ' + cloudData.invoicePhotos.length + ' عکس فاکتور دریافت شدند.');" +
            "   alert('بازیابی اطلاعات و عکس‌های فاکتور انجام شد.');" +
            "  } else {" +
            "   localStorage.setItem(cloudSeenKey(u.uid), generation || '');" +
            "   await syncCloud(true);" +
            "  }" +
            " } else {" +
            "  localStorage.removeItem(cloudSeenKey(u.uid));" +
            "  await syncCloud(true);" +
            " }" +
            " if (window.queueBackgroundSyncNow) window.queueBackgroundSyncNow();" +
            "};" +
            "window.googleSignIn = async function() {" +
            " try {" +
            "  if (typeof window.AndroidGoogleAuth !== 'undefined' && window.AndroidGoogleAuth) {" +
            "   const idToken = await new Promise((resolve, reject) => {" +
            "    window.onNativeGoogleSignInSuccess = resolve;" +
            "    window.onNativeGoogleSignInError = reject;" +
            "    window.AndroidGoogleAuth.signIn();" +
            "   });" +
            "   await window.completeNativeGoogleSignIn(idToken);" +
            "  } else { throw new Error('ورود گوگل اندروید در دسترس نیست.'); }" +
            " } catch(e) { setCloudStatus('خطا: ' + (e && e.message ? e.message : e)); alert('ورود با گوگل انجام نشد. ' + (e && e.message ? e.message : e)); }" +
            "};";

        webView.evaluateJavascript(script, null);
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQUEST_RESTORE_FILE || requestCode == REQUEST_INVOICE_CAMERA || requestCode == REQUEST_INVOICE_GALLERY) {
            if (pendingFileChooser != null) {
                Uri[] result = null;
                if (resultCode == RESULT_OK) {
                    if (requestCode == REQUEST_INVOICE_CAMERA) {
                        if (pendingCameraUri != null) result = new Uri[]{pendingCameraUri};
                    } else if (data != null) {
                        if (data.getClipData() != null) {
                            ClipData clip = data.getClipData();
                            result = new Uri[clip.getItemCount()];
                            for (int i = 0; i < clip.getItemCount(); i++) result[i] = clip.getItemAt(i).getUri();
                        } else if (data.getData() != null) {
                            result = new Uri[]{data.getData()};
                        }
                    }
                }
                pendingFileChooser.onReceiveValue(result);
                pendingFileChooser = null;
            }
            if (requestCode == REQUEST_INVOICE_CAMERA && (resultCode != RESULT_OK)) pendingCameraUri = null;
            return;
        }
        if (requestCode == REQUEST_PICK_CONTACT) {
            if (resultCode == RESULT_OK && data != null && data.getData() != null) {
                String name = "", phone = "";
                try (Cursor cursor = getContentResolver().query(data.getData(),
                        new String[]{ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER},
                        null, null, null)) {
                    if (cursor != null && cursor.moveToFirst()) {
                        int nameIndex = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME);
                        int phoneIndex = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER);
                        if (nameIndex >= 0) name = cursor.getString(nameIndex);
                        if (phoneIndex >= 0) phone = cursor.getString(phoneIndex);
                    }
                } catch (Exception e) {
                    android.widget.Toast.makeText(this, "خواندن مخاطب ناموفق بود: " + e.getMessage(), android.widget.Toast.LENGTH_LONG).show();
                }
                webView.evaluateJavascript("window.onNativeContactPicked && window.onNativeContactPicked("
                        + JSONObject.quote(name == null ? "" : name) + ","
                        + JSONObject.quote(phone == null ? "" : phone) + ");", null);
            }
            return;
        }
        if (requestCode == REQUEST_VOICE) {
            String spoken = "";
            if (resultCode == RESULT_OK && data != null) {
                java.util.ArrayList<String> results =
                        data.getStringArrayListExtra(android.speech.RecognizerIntent.EXTRA_RESULTS);
                if (results != null && !results.isEmpty()) spoken = results.get(0);
            }
            if (webView != null) {
                webView.evaluateJavascript("window.onNativeVoiceResult && window.onNativeVoiceResult("
                        + JSONObject.quote(spoken) + ");", null);
            }
            return;
        }
        if (requestCode == REQUEST_SAVE_FILE) {
            if (resultCode == RESULT_OK && data != null && data.getData() != null && pendingSaveBytes != null) {
                try (OutputStream out = getContentResolver().openOutputStream(data.getData())) {
                    if (out == null) throw new IllegalStateException("امکان ذخیره فایل وجود ندارد");
                    out.write(pendingSaveBytes);
                    android.widget.Toast.makeText(this, "فایل با موفقیت ذخیره شد.", android.widget.Toast.LENGTH_LONG).show();
                } catch (Exception e) {
                    android.widget.Toast.makeText(this, "ذخیره فایل ناموفق بود: " + e.getMessage(), android.widget.Toast.LENGTH_LONG).show();
                }
            }
            pendingSaveBytes = null;
        }
    }

    // Known gallery apps, most preferred first. Samsung Gallery first:
    // Feri's phone must open Gallery directly, not Google Photos.
    private static final String[] GALLERY_PACKAGES = {
            "com.sec.android.gallery3d",       // Samsung Gallery
            "com.miui.gallery",                // Xiaomi
            "com.coloros.gallery3d",           // Oppo / Realme (ColorOS)
            "com.oneplus.gallery",             // OnePlus
            "com.vivo.gallery",                // Vivo
            "com.huawei.photos",               // Huawei
            "com.sonymobile.album",            // Sony Album
            "com.lge.gallery",                 // LG
            "com.asus.gallery",                // Asus
            "com.motorola.motogallery",        // Motorola
            "com.android.gallery3d",           // AOSP Gallery
            "com.google.android.apps.photos"   // Google Photos (last resort)
    };

    private Intent galleryIntent(String action, String pkg, boolean allowMultiple) {
        Intent intent = new Intent(action);
        if (Intent.ACTION_PICK.equals(action)) {
            // setDataAndType, not setType after the constructor: setType()
            // would clear the data URI (and setData() would clear the type).
            intent.setDataAndType(
                    MediaStore.Images.Media.EXTERNAL_CONTENT_URI, "image/*");
        } else {
            intent.setType("image/*");
            intent.addCategory(Intent.CATEGORY_OPENABLE);
        }
        if (pkg != null) intent.setPackage(pkg);
        if (allowMultiple) intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        return intent;
    }

    private void launchInvoiceGallery(boolean allowMultiple) {
        // 1) A known gallery app, targeted explicitly with setPackage so
        //    Android opens it directly with no resolver/chooser sheet.
        //    ACTION_PICK first; some galleries only handle GET_CONTENT.
        for (String pkg : GALLERY_PACKAGES) {
            for (String action : new String[]{
                    Intent.ACTION_PICK, Intent.ACTION_GET_CONTENT}) {
                Intent intent = galleryIntent(action, pkg, allowMultiple);
                if (intent.resolveActivity(getPackageManager()) == null) continue;
                try {
                    startActivityForResult(intent, REQUEST_INVOICE_GALLERY);
                    return;
                } catch (Exception ignored) {
                    // Package present but its pick screen refused to open;
                    // fall through to the next candidate.
                }
            }
        }
        // 2) No known gallery installed: plain ACTION_PICK with no
        //    Intent.createChooser wrapper. If several apps handle it and
        //    the user has no default, Android may still show its resolver,
        //    but that is only this last-resort path.
        startActivityForResult(
                galleryIntent(Intent.ACTION_PICK, null, allowMultiple),
                REQUEST_INVOICE_GALLERY);
    }

    private void launchInvoiceCamera() throws Exception {
        File folder = new File(getCacheDir(), "shared-images");
        if (!folder.exists() && !folder.mkdirs()) throw new IllegalStateException("ساخت پوشه موقت عکس ناموفق بود");
        File photo = File.createTempFile("invoice_", ".jpg", folder);
        pendingCameraUri = FileProvider.getUriForFile(this, getPackageName() + ".fileprovider", photo);
        Intent camera = new Intent(android.provider.MediaStore.ACTION_IMAGE_CAPTURE);
        camera.putExtra(android.provider.MediaStore.EXTRA_OUTPUT, pendingCameraUri);
        camera.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
        if (camera.resolveActivity(getPackageManager()) == null) throw new IllegalStateException("برنامه دوربین در گوشی پیدا نشد");
        startActivityForResult(camera, REQUEST_INVOICE_CAMERA);
    }


    private void voiceCallback(String fn, String text) {
        if (webView != null) {
            webView.evaluateJavascript("window." + fn + " && window." + fn + "("
                    + JSONObject.quote(text == null ? "" : text) + ");", null);
        }
    }

    private String joinVoiceText(String first, String second) {
        String a = first == null ? "" : first.trim();
        String b = second == null ? "" : second.trim();
        if (a.isEmpty()) return b;
        if (b.isEmpty()) return a;
        return a + " " + b;
    }

    private String combinedVoiceText() {
        return joinVoiceText(voiceAccumulated, voiceCurrentPartial);
    }

    /** Folds one finished segment into the accumulated transcript. */
    private boolean appendVoiceSegment(String segment) {
        String text = segment == null ? "" : segment.trim();
        if (text.isEmpty()) return false;
        voiceAccumulated = joinVoiceText(voiceAccumulated, text);
        voiceEmptyRestarts = 0;
        voiceLastTextAt = System.currentTimeMillis();
        return true;
    }

    private void cancelVoiceRunnables() {
        if (voiceRestartRunnable != null) {
            voiceHandler.removeCallbacks(voiceRestartRunnable);
            voiceRestartRunnable = null;
        }
        if (voiceStopFallbackRunnable != null) {
            voiceHandler.removeCallbacks(voiceStopFallbackRunnable);
            voiceStopFallbackRunnable = null;
        }
    }

    /**
     * Terminal delivery for a session, exactly once. Sends the accumulated
     * transcript (plus any live partial) as the final result; only when
     * there is no text at all does it send the given error instead.
     */
    private void finishVoiceSession(int session, String errorIfEmpty) {
        if (session != voiceSession || voiceTerminalDelivered) return;
        voiceTerminalDelivered = true;
        voiceActive = false;
        voiceSegmentActive = false;
        cancelVoiceRunnables();
        String text = combinedVoiceText();
        // Invalidate late recognizer callbacks before destroying it:
        // cancel()/destroy() commonly raise ERROR_CLIENT afterwards.
        voiceSession++;
        if (speechRecognizer != null) {
            try { speechRecognizer.cancel(); } catch (Exception ignored) {}
            try { speechRecognizer.destroy(); } catch (Exception ignored) {}
            speechRecognizer = null;
        }
        voiceAccumulated = "";
        voiceCurrentPartial = "";
        lastVoicePartial = "";
        if (!text.isEmpty()) {
            voiceCallback("onNativeVoiceResult", text);
        } else {
            voiceCallback("onNativeVoiceError",
                    errorIfEmpty == null ? "error:no_match" : errorIfEmpty);
        }
    }

    /**
     * Restarts listening for the next segment unless the user tapped stop.
     * Guards against restart storms: too many consecutive restarts that
     * produced no new text, or no new text for VOICE_MAX_IDLE_MS, finish
     * the session with whatever was accumulated. Speaking resets both, so
     * dictation itself is effectively continuous until the mic tap.
     */
    private void scheduleVoiceRestart(int session, long delayMs) {
        if (session != voiceSession || voiceTerminalDelivered
                || !voiceActive || voiceStopRequested) return;
        if (voiceEmptyRestarts > VOICE_MAX_EMPTY_RESTARTS
                || System.currentTimeMillis() - voiceLastTextAt > VOICE_MAX_IDLE_MS) {
            finishVoiceSession(session, "error:no_match");
            return;
        }
        if (voiceRestartRunnable != null) {
            voiceHandler.removeCallbacks(voiceRestartRunnable);
        }
        voiceRestartRunnable = () -> {
            voiceRestartRunnable = null;
            if (session != voiceSession || voiceTerminalDelivered
                    || !voiceActive || voiceStopRequested) return;
            if (System.currentTimeMillis() - voiceLastTextAt > VOICE_MAX_IDLE_MS) {
                finishVoiceSession(session, "error:no_match");
                return;
            }
            startVoiceSegment(session);
        };
        voiceHandler.postDelayed(voiceRestartRunnable, delayMs);
    }

    private void startVoiceSegment(int session) {
        if (session != voiceSession || voiceTerminalDelivered
                || !voiceActive || voiceStopRequested) return;
        if (speechRecognizer == null) {
            finishVoiceSession(session, "unavailable");
            return;
        }
        Intent intent = new Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        intent.putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        intent.putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE, "fa-IR");
        intent.putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "fa-IR");
        intent.putExtra(android.speech.RecognizerIntent.EXTRA_CALLING_PACKAGE, getPackageName());
        // Generous silence windows so a thinking pause does not end the
        // segment. Many recognizers ignore these extras; the auto-restart
        // loop in the listener is what really keeps listening continuous.
        intent.putExtra(android.speech.RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS,
                VOICE_COMPLETE_SILENCE_MS);
        intent.putExtra(android.speech.RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS,
                VOICE_POSSIBLY_COMPLETE_SILENCE_MS);
        intent.putExtra(android.speech.RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS,
                VOICE_MINIMUM_LENGTH_MS);
        intent.putExtra(android.speech.RecognizerIntent.EXTRA_PARTIAL_RESULTS, true);
        intent.putExtra(android.speech.RecognizerIntent.EXTRA_MAX_RESULTS, 1);
        try {
            // Clear any half-finished previous segment. Its callbacks are
            // ignored because voiceSegmentActive is false until the new
            // segment starts below.
            try { speechRecognizer.cancel(); } catch (Exception ignored) {}
            voiceCurrentPartial = "";
            voiceSegmentActive = true;
            speechRecognizer.startListening(intent);
        } catch (Exception e) {
            voiceSegmentActive = false;
            // A start failure right after a restart is usually
            // RECOGNIZER_BUSY in disguise; retry through the same guarded
            // loop instead of killing the session (and its transcript).
            voiceEmptyRestarts++;
            scheduleVoiceRestart(session, 700L);
        }
    }

    private void beginInAppVoice() {
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)
                != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{android.Manifest.permission.RECORD_AUDIO}, 4202);
            return;
        }
        if (!android.speech.SpeechRecognizer.isRecognitionAvailable(this)) {
            voiceCallback("onNativeVoiceError", "unavailable");
            return;
        }
        // Fresh session: reset every flag so a stop from the previous
        // session can never leak into this one.
        cancelVoiceRunnables();
        if (speechRecognizer != null) {
            try { speechRecognizer.destroy(); } catch (Exception ignored) {}
            speechRecognizer = null;
        }
        voiceAccumulated = "";
        voiceCurrentPartial = "";
        lastVoicePartial = "";
        voiceEmptyRestarts = 0;
        voiceLastTextAt = System.currentTimeMillis();
        voiceStopRequested = false;
        voiceTerminalDelivered = false;
        voiceSegmentActive = false;
        voiceActive = true;
        // Session guard: a late callback from a previous recognizer, or an
        // onError arriving after onResults (common when stopListening() is
        // tapped), must not overwrite the result already sent to the page.
        final int session = ++voiceSession;
        speechRecognizer = android.speech.SpeechRecognizer.createSpeechRecognizer(this);
        speechRecognizer.setRecognitionListener(new android.speech.RecognitionListener() {
            @Override public void onReadyForSpeech(Bundle params) {}
            @Override public void onBeginningOfSpeech() {}
            @Override public void onRmsChanged(float rmsdB) {}
            @Override public void onBufferReceived(byte[] buffer) {}
            @Override public void onEndOfSpeech() {}
            @Override public void onError(int error) {
                if (session != voiceSession || voiceTerminalDelivered
                        || !voiceSegmentActive) return;
                voiceSegmentActive = false;
                if (voiceStopRequested) {
                    // Explicit mic tap: deliver what was heard, even if
                    // this segment produced nothing (ERROR_CLIENT from
                    // stopListening() lands here too).
                    finishVoiceSession(session, "error:no_match");
                    return;
                }
                if (error == android.speech.SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) {
                    finishVoiceSession(session, "permission");
                    return;
                }
                if (error == android.speech.SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED
                        || error == android.speech.SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE) {
                    finishVoiceSession(session, "error:" + error);
                    return;
                }
                // Recoverable: speech timeout, no-match, network/server,
                // recognizer busy, audio/client hiccups. Keep any words
                // already heard in this segment, then listen again.
                if (!appendVoiceSegment(voiceCurrentPartial)) {
                    voiceEmptyRestarts++;
                }
                voiceCurrentPartial = "";
                long delayMs = VOICE_RESTART_DELAY_MS;
                if (error == android.speech.SpeechRecognizer.ERROR_RECOGNIZER_BUSY) {
                    delayMs = 700L;
                } else if (error == android.speech.SpeechRecognizer.ERROR_NETWORK
                        || error == android.speech.SpeechRecognizer.ERROR_NETWORK_TIMEOUT
                        || error == android.speech.SpeechRecognizer.ERROR_SERVER
                        || error == android.speech.SpeechRecognizer.ERROR_TOO_MANY_REQUESTS) {
                    // Slower retry so a dead network cannot spin the mic.
                    delayMs = 1200L;
                } else if (error != android.speech.SpeechRecognizer.ERROR_SPEECH_TIMEOUT
                        && error != android.speech.SpeechRecognizer.ERROR_NO_MATCH) {
                    delayMs = 600L;
                }
                scheduleVoiceRestart(session, delayMs);
            }
            @Override public void onResults(Bundle results) {
                if (session != voiceSession || voiceTerminalDelivered
                        || !voiceSegmentActive) return;
                voiceSegmentActive = false;
                java.util.ArrayList<String> matches = results.getStringArrayList(
                        android.speech.SpeechRecognizer.RESULTS_RECOGNITION);
                String spoken = (matches != null && !matches.isEmpty()) ? matches.get(0) : null;
                // A final segment replaces its own partial; if the final
                // is empty, keep the partial words instead of losing them.
                if (spoken == null || spoken.trim().isEmpty()) {
                    spoken = voiceCurrentPartial;
                }
                if (!appendVoiceSegment(spoken)) {
                    voiceEmptyRestarts++;
                }
                voiceCurrentPartial = "";
                if (voiceStopRequested) {
                    finishVoiceSession(session, "error:no_match");
                } else {
                    // Segment done, user has not tapped stop: keep going.
                    scheduleVoiceRestart(session, VOICE_RESTART_DELAY_MS);
                }
            }
            @Override public void onPartialResults(Bundle partialResults) {
                if (session != voiceSession || voiceTerminalDelivered
                        || !voiceSegmentActive) return;
                java.util.ArrayList<String> matches = partialResults.getStringArrayList(
                        android.speech.SpeechRecognizer.RESULTS_RECOGNITION);
                if (matches != null && !matches.isEmpty()
                        && matches.get(0) != null && !matches.get(0).trim().isEmpty()) {
                    String partial = matches.get(0).trim();
                    if (!partial.equals(voiceCurrentPartial)) {
                        voiceLastTextAt = System.currentTimeMillis();
                    }
                    voiceCurrentPartial = partial;
                    // Live text is the whole session so far, not just
                    // this segment.
                    lastVoicePartial = combinedVoiceText();
                    voiceCallback("onNativeVoicePartial", lastVoicePartial);
                }
            }
            @Override public void onEvent(int eventType, Bundle params) {}
        });
        startVoiceSegment(session);
    }

    /** Explicit stop from JS (mic tap): flush, then deliver accumulated. */
    private void stopInAppVoice() {
        if (!voiceActive || voiceTerminalDelivered) return;
        final int session = voiceSession;
        voiceStopRequested = true;
        if (voiceRestartRunnable != null) {
            voiceHandler.removeCallbacks(voiceRestartRunnable);
            voiceRestartRunnable = null;
        }
        if (speechRecognizer != null && voiceSegmentActive) {
            try {
                // Give the recognizer a brief chance to flush the last
                // words via onResults/onError; the fallback below still
                // delivers accumulated + partial well inside the page's
                // own 900 ms stop timeout.
                speechRecognizer.stopListening();
            } catch (Exception ignored) {
                finishVoiceSession(session, "error:no_match");
                return;
            }
            if (voiceStopFallbackRunnable != null) {
                voiceHandler.removeCallbacks(voiceStopFallbackRunnable);
            }
            voiceStopFallbackRunnable = () -> {
                voiceStopFallbackRunnable = null;
                finishVoiceSession(session, "error:no_match");
            };
            voiceHandler.postDelayed(voiceStopFallbackRunnable, VOICE_STOP_FLUSH_MS);
        } else {
            // Between segments: nothing to flush, deliver right away
            // (accumulated text even if the last segment was empty).
            finishVoiceSession(session, "error:no_match");
        }
    }

    @Override public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == 4202) {
            if (grantResults.length > 0 && grantResults[0] == android.content.pm.PackageManager.PERMISSION_GRANTED) {
                beginInAppVoice();
            } else {
                voiceCallback("onNativeVoiceError", "permission");
            }
        }
    }

    private class GoogleAuthBridge {
        @JavascriptInterface public void signIn() {
            runOnUiThread(MainActivity.this::beginGoogleSignIn);
        }
    }

    private void beginGoogleSignIn() {
        GetSignInWithGoogleOption option = new GetSignInWithGoogleOption.Builder(
                getString(R.string.default_web_client_id))
                .build();
        GetCredentialRequest request = new GetCredentialRequest.Builder()
                .addCredentialOption(option)
                .build();

        credentialManager.getCredentialAsync(
                this, request, new CancellationSignal(), getMainExecutor(),
                new CredentialManagerCallback<GetCredentialResponse, GetCredentialException>() {
                    @Override public void onResult(@NonNull GetCredentialResponse response) {
                        handleGoogleCredential(response.getCredential());
                    }
                    @Override public void onError(@NonNull GetCredentialException e) {
                        sendAuthError(e.getMessage());
                    }
                });
    }

    private void handleGoogleCredential(Credential credential) {
        if (!(credential instanceof CustomCredential)
                || !GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL.equals(credential.getType())) {
            sendAuthError("نوع اطلاعات ورود گوگل پشتیبانی نمی‌شود.");
            return;
        }
        try {
            GoogleIdTokenCredential googleCredential =
                    GoogleIdTokenCredential.createFrom(((CustomCredential) credential).getData());
            String idToken = googleCredential.getIdToken();
            AuthCredential firebaseCredential = GoogleAuthProvider.getCredential(idToken, null);
            FirebaseAuth.getInstance().signInWithCredential(firebaseCredential)
                    .addOnCompleteListener(task -> {
                        if (task.isSuccessful()) {
                            BackgroundSyncStore.markState(this, "idle", "");
                            BackgroundSyncStore.enqueue(this);
                        } else {
                            BackgroundSyncStore.markState(this, "needs_sign_in",
                                    "ورود پس‌زمینه کامل نشد؛ یک بار داخل برنامه وارد حساب گوگل شو.");
                        }
                        webView.post(() -> webView.evaluateJavascript(
                                "window.onNativeGoogleSignInSuccess && window.onNativeGoogleSignInSuccess("
                                        + JSONObject.quote(idToken) + ");", null));
                    });
        } catch (Exception e) {
            sendAuthError(e.getMessage());
        }
    }

    private void sendAuthError(String message) {
        webView.post(() -> webView.evaluateJavascript(
                "window.onNativeGoogleSignInError && window.onNativeGoogleSignInError("
                        + JSONObject.quote(message == null ? "خطای ورود گوگل" : message) + ");", null));
    }

    private class AndroidBridge {
        @JavascriptInterface public void pickContact() {
            runOnUiThread(() -> {
                try {
                    Intent intent = new Intent(Intent.ACTION_PICK, ContactsContract.CommonDataKinds.Phone.CONTENT_URI);
                    if (intent.resolveActivity(getPackageManager()) == null) throw new IllegalStateException("دفترچه تلفن در دسترس نیست");
                    startActivityForResult(intent, REQUEST_PICK_CONTACT);
                } catch (Exception e) {
                    android.widget.Toast.makeText(MainActivity.this, "بازکردن دفترچه تلفن ناموفق بود: " + e.getMessage(), android.widget.Toast.LENGTH_LONG).show();
                }
            });
        }

        @JavascriptInterface public String getWidgetPending() {
            return WidgetStore.pendingJson(MainActivity.this);
        }

        @JavascriptInterface public void setLedgerMirror(String recordsJson) {
            BackgroundSyncStore.setLedgerMirror(MainActivity.this, recordsJson);
        }

        @JavascriptInterface public void clearWidgetPending() {
            WidgetStore.clearPending(MainActivity.this);
        }

        @JavascriptInterface public void setWidgetState(long goal, double sharePct) {
            WidgetStore.prefs(MainActivity.this).edit()
                    .putLong(WidgetStore.KEY_GOAL, goal)
                    .putFloat(WidgetStore.KEY_SHARE_PCT, (float) sharePct)
                    .apply();
            WidgetStore.refresh(MainActivity.this);
        }

        @JavascriptInterface public void setDailyGoalEnabled(boolean enabled) {
            WidgetStore.prefs(MainActivity.this).edit()
                    .putBoolean("farshad_goal_enabled", enabled)
                    .apply();
            WidgetStore.refresh(MainActivity.this);
        }

        @JavascriptInterface public void setWidgetTiming(boolean enabled, int hours) {
            WidgetStore.setTiming(MainActivity.this, enabled, hours);
        }

        /**
         * Widget theme (v126 item 4). mode: "app" (follow the app
         * day/night theme, default) | "light" | "dark";
         * appTheme: current app theme "light" | "dark".
         * App side: keep the choice in localStorage
         * 'farshad-widget-theme' and call this on change and on
         * app-theme change for an instant widget repaint.
         */
        @JavascriptInterface public void setWidgetTheme(String mode, String appTheme) {
            WidgetStore.setWidgetTheme(MainActivity.this, mode, appTheme);
        }

        @JavascriptInterface public void setWaterSources(String json) {
            WidgetStore.setSources(MainActivity.this, json);
        }

        @JavascriptInterface public void setInvoicePickerMode(String mode) {
            if ("camera".equals(mode) || "gallery".equals(mode)) {
                nextInvoicePickerMode = mode;
            }
        }

        @JavascriptInterface public boolean queueBackgroundSync(String payload, String metaJson) {
            return BackgroundSyncStore.queue(MainActivity.this, payload, metaJson);
        }

        @JavascriptInterface public void clearBackgroundSync(String queueId) {
            BackgroundSyncStore.clearIfQueueId(MainActivity.this, queueId);
        }

        @JavascriptInterface public String getBackgroundSyncState() {
            return BackgroundSyncStore.stateJson(MainActivity.this);
        }

        @JavascriptInterface public void requestBackgroundSync() {
            BackgroundSyncStore.enqueue(MainActivity.this);
        }

        @JavascriptInterface public void clearBackgroundSyncAndSignOut() {
            BackgroundSyncStore.clearAll(MainActivity.this);
            FirebaseAuth.getInstance().signOut();
        }

        @JavascriptInterface public void saveTextFile(String filename, String content, String mimeType) {
            runOnUiThread(() -> {
                try {
                    String safeName = (filename == null || filename.trim().isEmpty()) ? "backup.json" : filename.replaceAll("[^A-Za-z0-9._-]", "_");
                    pendingSaveBytes = (content == null ? "" : content).getBytes(StandardCharsets.UTF_8);
                    Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
                    intent.addCategory(Intent.CATEGORY_OPENABLE);
                    intent.setType(mimeType == null || mimeType.isEmpty() ? "application/octet-stream" : mimeType);
                    intent.putExtra(Intent.EXTRA_TITLE, safeName);
                    startActivityForResult(intent, REQUEST_SAVE_FILE);
                } catch (Exception e) {
                    pendingSaveBytes = null;
                    android.widget.Toast.makeText(MainActivity.this, "بازکردن محل ذخیره فایل ناموفق بود: " + e.getMessage(), android.widget.Toast.LENGTH_LONG).show();
                }
            });
        }

        @JavascriptInterface public void copyText(String text) {
            runOnUiThread(() -> {
                ClipboardManager clipboard = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                clipboard.setPrimaryClip(ClipData.newPlainText("گزارش روزانه", text == null ? "" : text));
            });
        }

        @JavascriptInterface public void shareText(String title, String text) {
            runOnUiThread(() -> {
                Intent intent = new Intent(Intent.ACTION_SEND);
                intent.setType("text/plain");
                intent.putExtra(Intent.EXTRA_SUBJECT, title == null ? "حساب سرویس‌های آب" : title);
                intent.putExtra(Intent.EXTRA_TEXT, text == null ? "" : text);
                startActivity(Intent.createChooser(intent, "اشتراک‌گذاری گزارش"));
            });
        }

        @JavascriptInterface public void shareImageBase64(String encoded, String filename) {
            runOnUiThread(() -> {
                try {
                    byte[] bytes = Base64.decode(encoded, Base64.DEFAULT);
                    File folder = new File(getCacheDir(), "shared-images");
                    if (!folder.exists() && !folder.mkdirs()) throw new IllegalStateException("ساخت پوشه موقت تصویر ناموفق بود");
                    String safeName = (filename == null || filename.trim().isEmpty() ? "gozaresh.png" : filename).replaceAll("[^A-Za-z0-9._-]", "_");
                    if (!safeName.toLowerCase().endsWith(".png")) safeName += ".png";
                    File imageFile = new File(folder, safeName);
                    try (FileOutputStream output = new FileOutputStream(imageFile)) { output.write(bytes); output.flush(); }
                    Uri uri = FileProvider.getUriForFile(MainActivity.this, getPackageName() + ".fileprovider", imageFile);
                    Intent intent = new Intent(Intent.ACTION_SEND);
                    intent.setType("image/png");
                    intent.putExtra(Intent.EXTRA_STREAM, uri);
                    intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    intent.setClipData(ClipData.newUri(getContentResolver(), "گزارش تصویری", uri));
                    startActivity(Intent.createChooser(intent, "اشتراک‌گذاری تصویر"));
                } catch (Exception e) {
                    android.widget.Toast.makeText(MainActivity.this, "اشتراک‌گذاری تصویر ناموفق بود: " + e.getMessage(), android.widget.Toast.LENGTH_LONG).show();
                }
            });
        }

        @JavascriptInterface public boolean saveImageToGalleryBase64(String encoded, String filename) {
            Uri imageUri = null;
            try {
                byte[] imageBytes = Base64.decode(encoded, Base64.DEFAULT);
                String normalizedName = (filename == null || filename.trim().isEmpty() ? "gozaresh.png" : filename)
                        .replaceAll("[^A-Za-z0-9._-]", "_");
                final String safeName = normalizedName.toLowerCase().endsWith(".png")
                        ? normalizedName : normalizedName + ".png";

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    ContentValues values = new ContentValues();
                    values.put(MediaStore.Images.Media.DISPLAY_NAME, safeName);
                    values.put(MediaStore.Images.Media.MIME_TYPE, "image/png");
                    values.put(MediaStore.Images.Media.RELATIVE_PATH,
                            Environment.DIRECTORY_PICTURES + "/دفتر هوشمند فرشاد");
                    values.put(MediaStore.Images.Media.IS_PENDING, 1);
                    imageUri = getContentResolver().insert(
                            MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values);
                    if (imageUri == null) throw new IllegalStateException("ساخت فایل در گالری ناموفق بود");
                    try (OutputStream output = getContentResolver().openOutputStream(imageUri)) {
                        if (output == null) throw new IllegalStateException("دسترسی نوشتن به گالری برقرار نشد");
                        output.write(imageBytes);
                        output.flush();
                    }
                    ContentValues ready = new ContentValues();
                    ready.put(MediaStore.Images.Media.IS_PENDING, 0);
                    getContentResolver().update(imageUri, ready, null, null);
                    runOnUiThread(() -> android.widget.Toast.makeText(
                            MainActivity.this, "تصویر گزارش در گالری ذخیره شد.",
                            android.widget.Toast.LENGTH_LONG).show());
                    return true;
                }

                // Android versions before 10 use the system save-location picker.
                pendingSaveBytes = imageBytes;
                runOnUiThread(() -> {
                    try {
                        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
                        intent.addCategory(Intent.CATEGORY_OPENABLE);
                        intent.setType("image/png");
                        intent.putExtra(Intent.EXTRA_TITLE, safeName);
                        startActivityForResult(intent, REQUEST_SAVE_FILE);
                    } catch (Exception e) {
                        pendingSaveBytes = null;
                        android.widget.Toast.makeText(MainActivity.this,
                                "بازکردن محل ذخیره تصویر ناموفق بود: " + e.getMessage(),
                                android.widget.Toast.LENGTH_LONG).show();
                    }
                });
                return true;
            } catch (Exception e) {
                if (imageUri != null) {
                    try { getContentResolver().delete(imageUri, null, null); } catch (Exception ignored) {}
                }
                runOnUiThread(() -> android.widget.Toast.makeText(
                        MainActivity.this, "ذخیره تصویر در گالری ناموفق بود: " + e.getMessage(),
                        android.widget.Toast.LENGTH_LONG).show());
                return false;
            }
        }

        @JavascriptInterface public void scheduleReminders(String json) {
            runOnUiThread(() -> {
                try {
                    android.app.AlarmManager alarms =
                            (android.app.AlarmManager) getSystemService(Context.ALARM_SERVICE);
                    if (alarms == null) return;
                    // Parse/validate first: bad JSON must not wipe the
                    // alarms that are already armed.
                    org.json.JSONArray items = new org.json.JSONArray(json == null ? "[]" : json);
                    // Cancel previous reminder alarms (ids 9100..9299, multiple reminders).
                    for (int i = 0; i < 200; i++) {
                        Intent cancelIntent = new Intent(MainActivity.this, ReminderReceiver.class);
                        int flags = android.app.PendingIntent.FLAG_NO_CREATE;
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) flags |= android.app.PendingIntent.FLAG_IMMUTABLE;
                        android.app.PendingIntent existing = android.app.PendingIntent.getBroadcast(
                                MainActivity.this, 9100 + i, cancelIntent, flags);
                        if (existing != null) { alarms.cancel(existing); existing.cancel(); }
                    }
                    // Persist so ReminderReceiver can re-arm the alarms
                    // after a reboot (alarms do not survive BOOT_COMPLETED).
                    getSharedPreferences(ReminderReceiver.PREFS, Context.MODE_PRIVATE)
                            .edit()
                            .putString(ReminderReceiver.PREF_ITEMS, items.toString())
                            .apply();
                    // Android 12+: exact alarms need the user's
                    // "Alarms & reminders" grant; without it setExact*
                    // throws SecurityException and NO reminder is set.
                    // Fall back to an inexact while-idle alarm instead.
                    boolean canExact = Build.VERSION.SDK_INT < Build.VERSION_CODES.S
                            || alarms.canScheduleExactAlarms();
                    for (int i = 0; i < items.length(); i++) {
                        org.json.JSONObject item = items.optJSONObject(i);
                        if (item == null) continue;
                        int id = item.optInt("id", 9100 + i);
                        long at = item.optLong("at", 0);
                        String text = item.optString("text", "یادآور");
                        if (at <= System.currentTimeMillis()) continue;
                        Intent intent = new Intent(MainActivity.this, ReminderReceiver.class);
                        intent.putExtra("id", id);
                        intent.putExtra("text", text);
                        int flags = android.app.PendingIntent.FLAG_UPDATE_CURRENT;
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) flags |= android.app.PendingIntent.FLAG_IMMUTABLE;
                        android.app.PendingIntent pending = android.app.PendingIntent.getBroadcast(
                                MainActivity.this, id, intent, flags);
                        if (canExact) {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                                alarms.setExactAndAllowWhileIdle(
                                        android.app.AlarmManager.RTC_WAKEUP, at, pending);
                            } else {
                                alarms.setExact(android.app.AlarmManager.RTC_WAKEUP, at, pending);
                            }
                        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                            alarms.setAndAllowWhileIdle(
                                    android.app.AlarmManager.RTC_WAKEUP, at, pending);
                        } else {
                            alarms.set(android.app.AlarmManager.RTC_WAKEUP, at, pending);
                        }
                    }
                } catch (Exception e) {
                    android.widget.Toast.makeText(MainActivity.this,
                            "زمان‌بندی یادآور ناموفق بود: " + e.getMessage(),
                            android.widget.Toast.LENGTH_LONG).show();
                }
            });
        }

        @JavascriptInterface public void startVoice() {
            runOnUiThread(MainActivity.this::beginInAppVoice);
        }

        @JavascriptInterface public void stopVoice() {
            runOnUiThread(MainActivity.this::stopInAppVoice);
        }

        @JavascriptInterface public void printHtml(String html) {
            runOnUiThread(() -> {
                WebView printView = new WebView(MainActivity.this);
                printView.getSettings().setJavaScriptEnabled(false);
                printView.setWebViewClient(new WebViewClient() {
                    private boolean started;
                    @Override public void onPageFinished(WebView view, String url) {
                        if (started) return;
                        started = true;
                        PrintManager printManager = (PrintManager) getSystemService(Context.PRINT_SERVICE);
                        PrintDocumentAdapter adapter = view.createPrintDocumentAdapter("Factor-Water-Service");
                        PrintAttributes attributes = new PrintAttributes.Builder()
                                .setMediaSize(PrintAttributes.MediaSize.ISO_A4)
                                .setResolution(new PrintAttributes.Resolution("pdf", "PDF", 300, 300))
                                .setMinMargins(PrintAttributes.Margins.NO_MARGINS)
                                .build();
                        printManager.print("فاکتور سرویس آب", adapter, attributes);
                    }
                });
                String printable = html == null ? "" : html.replace("window.onload=()=>window.print()", "");
                printView.loadDataWithBaseURL(null, printable, "text/html", "UTF-8", null);
            });
        }
    }

    @Override protected void onPause() {
        // Continuous listening must not keep the mic (or restart loop)
        // running in the background: leaving the app ends the session
        // and delivers whatever was heard so far.
        if (voiceActive && !voiceTerminalDelivered) {
            finishVoiceSession(voiceSession, "error:no_match");
        }
        super.onPause();
    }

    @Override protected void onDestroy() {
        voiceSession++;
        voiceActive = false;
        voiceStopRequested = true;
        voiceTerminalDelivered = true;
        voiceSegmentActive = false;
        cancelVoiceRunnables();
        if (speechRecognizer != null) {
            try { speechRecognizer.cancel(); } catch (Exception ignored) {}
            try { speechRecognizer.destroy(); } catch (Exception ignored) {}
            speechRecognizer = null;
        }
        super.onDestroy();
    }

    @Override public void onBackPressed() {
        if (webView != null && webView.canGoBack()) webView.goBack();
        else super.onBackPressed();
    }
}
