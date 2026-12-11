package ir.farshad.waterinvoice;

import android.app.Activity;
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

import com.google.android.libraries.identity.googleid.GetGoogleIdOption;
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption;
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential;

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

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        credentialManager = CredentialManager.create(this);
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

    @Override protected void onResume() { super.onResume(); }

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
                    bg.setColor(android.graphics.Color.rgb(23, 27, 37));
                    bg.setCornerRadius(24 * getResources().getDisplayMetrics().density);
                    bg.setStroke((int)(1 * getResources().getDisplayMetrics().density), android.graphics.Color.rgb(65, 72, 88));
                    if (dialog.getWindow() != null) dialog.getWindow().setBackgroundDrawable(bg);
                    dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setTextColor(android.graphics.Color.rgb(132, 190, 255));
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
                            // Open the device's Gallery image collection directly on every Android version.
                            // ACTION_PICK_IMAGES opens Android's generic Photo Picker, not necessarily the Gallery app.
                            Intent gallery = new Intent(Intent.ACTION_PICK, MediaStore.Images.Media.EXTERNAL_CONTENT_URI);
                            gallery.setType("image/*");
                            gallery.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                            startActivityForResult(gallery, REQUEST_INVOICE_GALLERY);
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
            "  if (await window.appConfirm('برای این حساب، پشتیبان ابری پیدا شد. اطلاعات ابری جایگزین اطلاعات فعلی این گوشی شود؟\\nتأیید = بازیابی از ابر\\nلغو = نگه‌داشتن اطلاعات گوشی و بارگذاری آن به ابر')) {" +
            "   const d = snap.data(); records = Array.isArray(d.records) ? d.records : [];" +
            "   localStorage.setItem(STORE, JSON.stringify(records));" +
            "   if (Array.isArray(d.customers)) localStorage.setItem('waterServiceCustomers_v1', JSON.stringify(d.customers));" +
            "   if (d.customerPhones && typeof d.customerPhones === 'object') { customerPhones = d.customerPhones; localStorage.setItem('waterServiceCustomerPhones_v1', JSON.stringify(customerPhones)); }" +
            "   render(); alert('اطلاعات ابری بازیابی شد.');" +
            "  } else { await syncCloud(true); }" +
            " } else { await syncCloud(true); alert('اتصال انجام شد و اطلاعات فعلی در حساب گوگل ذخیره شد.'); }" +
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
        if (speechRecognizer != null) {
            try { speechRecognizer.destroy(); } catch (Exception ignored) {}
        }
        lastVoicePartial = "";
        speechRecognizer = android.speech.SpeechRecognizer.createSpeechRecognizer(this);
        speechRecognizer.setRecognitionListener(new android.speech.RecognitionListener() {
            @Override public void onReadyForSpeech(Bundle params) {}
            @Override public void onBeginningOfSpeech() {}
            @Override public void onRmsChanged(float rmsdB) {}
            @Override public void onBufferReceived(byte[] buffer) {}
            @Override public void onEndOfSpeech() {}
            @Override public void onError(int error) {
                if (lastVoicePartial != null && !lastVoicePartial.trim().isEmpty()
                        && (error == android.speech.SpeechRecognizer.ERROR_NO_MATCH
                         || error == android.speech.SpeechRecognizer.ERROR_SPEECH_TIMEOUT)) {
                    voiceCallback("onNativeVoiceResult", lastVoicePartial);
                } else {
                    voiceCallback("onNativeVoiceError", "error:" + error);
                }
            }
            @Override public void onResults(Bundle results) {
                java.util.ArrayList<String> matches = results.getStringArrayList(
                        android.speech.SpeechRecognizer.RESULTS_RECOGNITION);
                String spoken = (matches != null && !matches.isEmpty()) ? matches.get(0) : lastVoicePartial;
                voiceCallback("onNativeVoiceResult", spoken);
            }
            @Override public void onPartialResults(Bundle partialResults) {
                java.util.ArrayList<String> matches = partialResults.getStringArrayList(
                        android.speech.SpeechRecognizer.RESULTS_RECOGNITION);
                if (matches != null && !matches.isEmpty()) {
                    lastVoicePartial = matches.get(0);
                    voiceCallback("onNativeVoicePartial", lastVoicePartial);
                }
            }
            @Override public void onEvent(int eventType, Bundle params) {}
        });
        Intent intent = new Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        intent.putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        intent.putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE, "fa-IR");
        intent.putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "fa-IR");
        intent.putExtra(android.speech.RecognizerIntent.EXTRA_CALLING_PACKAGE, getPackageName());
        intent.putExtra(android.speech.RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 3000L);
        intent.putExtra(android.speech.RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 2000L);
        intent.putExtra(android.speech.RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 5000L);
        intent.putExtra(android.speech.RecognizerIntent.EXTRA_PARTIAL_RESULTS, true);
        intent.putExtra(android.speech.RecognizerIntent.EXTRA_MAX_RESULTS, 1);
        try {
            speechRecognizer.startListening(intent);
        } catch (Exception e) {
            voiceCallback("onNativeVoiceError", String.valueOf(e.getMessage()));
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
            webView.post(() -> webView.evaluateJavascript(
                    "window.onNativeGoogleSignInSuccess && window.onNativeGoogleSignInSuccess("
                            + JSONObject.quote(googleCredential.getIdToken()) + ");", null));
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

        @JavascriptInterface public void setInvoicePickerMode(String mode) {
            if ("camera".equals(mode) || "gallery".equals(mode)) {
                nextInvoicePickerMode = mode;
            }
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
                    // Cancel previous reminder alarms (ids 9100..9123).
                    for (int i = 0; i < 24; i++) {
                        Intent cancelIntent = new Intent(MainActivity.this, ReminderReceiver.class);
                        int flags = android.app.PendingIntent.FLAG_NO_CREATE;
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) flags |= android.app.PendingIntent.FLAG_IMMUTABLE;
                        android.app.PendingIntent existing = android.app.PendingIntent.getBroadcast(
                                MainActivity.this, 9100 + i, cancelIntent, flags);
                        if (existing != null) { alarms.cancel(existing); existing.cancel(); }
                    }
                    org.json.JSONArray items = new org.json.JSONArray(json == null ? "[]" : json);
                    for (int i = 0; i < items.length(); i++) {
                        org.json.JSONObject item = items.getJSONObject(i);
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
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                            alarms.setExactAndAllowWhileIdle(
                                    android.app.AlarmManager.RTC_WAKEUP, at, pending);
                        } else {
                            alarms.setExact(android.app.AlarmManager.RTC_WAKEUP, at, pending);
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
            runOnUiThread(() -> {
                if (speechRecognizer != null) {
                    try { speechRecognizer.stopListening(); } catch (Exception ignored) {}
                }
            });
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

    @Override public void onBackPressed() {
        if (webView != null && webView.canGoBack()) webView.goBack();
        else super.onBackPressed();
    }
}
