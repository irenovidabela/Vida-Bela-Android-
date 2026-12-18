package br.com.vidabela.app;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.ContentValues;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Bundle;
import android.provider.MediaStore;
import android.webkit.GeolocationPermissions;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.util.Base64;
import android.widget.Toast;

import androidx.webkit.WebViewCompat;
import androidx.webkit.WebMessageCompat;
import androidx.webkit.WebViewFeature;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

public class MainActivity extends Activity {
    private static final int LOCATION_REQUEST = 1001;
    private static final int FILE_CHOOSER_REQUEST = 1002;
    private static final int PDF_SAVE_REQUEST = 1003;
    private static final int MAX_PDF_BYTES = 10 * 1024 * 1024;
    private static final String HOME_URL = "https://script.google.com/macros/s/AKfycbwSesnMh9_Cv0HQk2iV9yMF6EYvLpFqR6OHasu4Yw9YhgQNWHADhf8HNRVV4GiT-a-CJQ/exec";

    private WebView webView;
    private GeolocationPermissions.Callback geoCallback;
    private String geoOrigin;
    private ValueCallback<Uri[]> filePathCallback;
    private Uri cameraImageUri;
    private File pendingPdf;
    private boolean savingPdf;

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        webView = new WebView(this);
        setContentView(webView);

        WebSettings s = webView.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setGeolocationEnabled(true);
        s.setJavaScriptCanOpenWindowsAutomatically(true);
        s.setSupportMultipleWindows(false);

        webView.setWebViewClient(new WebViewClient());

        webView.setWebChromeClient(new WebChromeClient() {
            @Override public void onGeolocationPermissionsShowPrompt(
                    String origin,
                    GeolocationPermissions.Callback callback) {
                geoOrigin = origin;
                geoCallback = callback;

                if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)
                        == PackageManager.PERMISSION_GRANTED) {
                    callback.invoke(origin, true, false);
                } else {
                    requestPermissions(
                            new String[]{
                                    Manifest.permission.ACCESS_FINE_LOCATION,
                                    Manifest.permission.ACCESS_COARSE_LOCATION
                            },
                            LOCATION_REQUEST
                    );
                }
            }

            @Override public boolean onShowFileChooser(
                    WebView webView,
                    ValueCallback<Uri[]> filePathCallbackParam,
                    FileChooserParams fileChooserParams) {

                if (filePathCallback != null) {
                    filePathCallback.onReceiveValue(null);
                }

                filePathCallback = filePathCallbackParam;

                Intent intent;

                try {
                    if (fileChooserParams.isCaptureEnabled()) {
                        ContentValues values = new ContentValues();
                        values.put(
                                MediaStore.Images.Media.DISPLAY_NAME,
                                "vida_bela_" + System.currentTimeMillis() + ".jpg"
                        );
                        values.put(
                                MediaStore.Images.Media.MIME_TYPE,
                                "image/jpeg"
                        );

                        cameraImageUri = getContentResolver().insert(
                                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                                values
                        );

                        intent = new Intent(MediaStore.ACTION_IMAGE_CAPTURE);
                        intent.putExtra(
                                MediaStore.EXTRA_OUTPUT,
                                cameraImageUri
                        );
                    } else {
                        intent = fileChooserParams.createIntent();
                    }

                    startActivityForResult(intent, FILE_CHOOSER_REQUEST);
                    return true;

                } catch (Exception e) {
                    filePathCallback = null;
                    return false;
                }
            }
        });

        if (savedInstanceState != null) {
            String pendingName = savedInstanceState.getString("pendingPdf");
            if (pendingName != null && pendingName.matches("vida_bela_pdf_[A-Za-z0-9_-]+[.]tmp")) {
                File restored = new File(getCacheDir(), pendingName);
                if (restored.isFile()) pendingPdf = restored;
            }
        }

        configurePdfDownload();
        webView.loadUrl(HOME_URL);
    }


    // O Apps Script executa a página em um iframe próprio. O script precisa
    // ler o blob no mesmo frame em que ele foi criado, não na página externa.
    private void configurePdfDownload() {
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)
                || !WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            webView.setDownloadListener((url, userAgent, disposition, mimeType, length) -> {
                if (url != null && url.startsWith("blob:")) {
                    showMessage("Atualize o Android System WebView ou abra o sistema no Chrome.");
                }
            });
            return;
        }

        Set<String> origins = new HashSet<>(Arrays.asList(
                "https://script.google.com",
                "https://*.googleusercontent.com"
        ));

        try {
            String script;
            try (InputStream input = getAssets().open("vida_bela_pdf.js");
                 ByteArrayOutputStream output = new ByteArrayOutputStream()) {
                byte[] buffer = new byte[4096];
                int count;
                while ((count = input.read(buffer)) != -1) {
                    output.write(buffer, 0, count);
                }
                script = new String(output.toByteArray(), StandardCharsets.UTF_8);
            }

            WebViewCompat.addWebMessageListener(
                    webView, "VidaBelaPdf", origins,
                    (view, message, sourceOrigin, isMainFrame, replyProxy) -> {
                        if (!isVidaBelaPage(view.getUrl()) || !isAppsScriptOrigin(sourceOrigin)) {
                            return;
                        }
                        if (message.getType() == WebMessageCompat.TYPE_STRING) {
                            receivePdf(message.getData());
                        }
                    }
            );

            WebViewCompat.addDocumentStartJavaScript(webView, script, origins);
        } catch (Exception e) {
            showMessage("O download de PDF não pôde ser ativado. Use o Chrome.");
        }
    }

    private boolean isVidaBelaPage(String url) {
        if (url == null) return false;
        Uri page = Uri.parse(url);
        Uri home = Uri.parse(HOME_URL);
        return "https".equals(page.getScheme())
                && home.getHost().equals(page.getHost())
                && home.getPath().equals(page.getPath())
                && (page.getPort() == -1 || page.getPort() == 443);
    }

    private boolean isAppsScriptOrigin(Uri origin) {
        if (origin == null || !"https".equals(origin.getScheme())
                || (origin.getPort() != -1 && origin.getPort() != 443)) return false;
        String host = origin.getHost();
        return host != null && (host.equals("script.google.com")
                || host.equals("script.googleusercontent.com")
                || host.endsWith("-script.googleusercontent.com")
                || host.endsWith(".script.googleusercontent.com"));
    }

    private void receivePdf(String payload) {
        if (pendingPdf != null || savingPdf) {
            showMessage("Já existe um PDF aguardando salvamento.");
            return;
        }

        // Limite de tamanho antes de decodificar e confirmação do cabeçalho PDF.
        if (payload == null || payload.length() > (MAX_PDF_BYTES * 4L / 3L + 4096)) {
            showMessage("PDF ausente ou maior que 10 MB.");
            return;
        }

        try {
            JSONObject request = new JSONObject(payload);
            String base64 = request.getString("base64");
            byte[] bytes = Base64.decode(base64, Base64.DEFAULT);
            if (bytes.length < 5 || bytes.length > MAX_PDF_BYTES
                    || bytes[0] != '%' || bytes[1] != 'P' || bytes[2] != 'D'
                    || bytes[3] != 'F' || bytes[4] != '-') {
                showMessage("O arquivo recebido não é um PDF válido.");
                return;
            }

            String name = request.optString("nome", "Entrega de chaves.pdf")
                    .replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", "_").trim();
            if (name.isEmpty() || name.equals(".") || name.equals("..")) name = "Entrega de chaves";
            if (name.length() > 180) name = name.substring(0, 180);
            if (!name.toLowerCase(Locale.ROOT).endsWith(".pdf")) name += ".pdf";

            // O arquivo privado temporário permite recuperar o PDF se a
            // atividade for recriada enquanto o seletor de arquivos estiver aberto.
            pendingPdf = File.createTempFile("vida_bela_pdf_", ".tmp", getCacheDir());
            try (FileOutputStream stream = new FileOutputStream(pendingPdf)) {
                stream.write(bytes);
            }

            Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.setType("application/pdf");
            intent.putExtra(Intent.EXTRA_TITLE, name);
            startActivityForResult(intent, PDF_SAVE_REQUEST);
        } catch (Exception e) {
            discardPendingPdf();
            showMessage("Não foi possível preparar o PDF para salvar.");
        }
    }

    private void discardPendingPdf() {
        if (pendingPdf != null) {
            pendingPdf.delete();
            pendingPdf = null;
        }
    }

    private void finishPdfSave(int resultCode, Intent data) {
        if (resultCode != RESULT_OK || data == null || data.getData() == null) {
            discardPendingPdf();
            return;
        }

        if (pendingPdf == null) {
            showMessage("O PDF expirou. Gere a folha novamente.");
            return;
        }

        final File source = pendingPdf;
        final Uri destination = data.getData();
        pendingPdf = null;
        savingPdf = true;

        new Thread(() -> {
            boolean success = false;
            try (FileInputStream input = new FileInputStream(source);
                 OutputStream output = getContentResolver().openOutputStream(destination, "w")) {
                if (output == null) throw new java.io.IOException("Destino indisponível");
                byte[] buffer = new byte[8192];
                int count;
                while ((count = input.read(buffer)) != -1) {
                    output.write(buffer, 0, count);
                }
                output.flush();
                success = true;
            } catch (Exception e) {
                success = false;
            } finally {
                source.delete();
            }

            final boolean saved = success;
            runOnUiThread(() -> {
                savingPdf = false;
                showMessage(saved ? "PDF salvo com sucesso!" : "Não foi possível salvar o PDF.");
            });
        }).start();
    }

    private void showMessage(String message) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show();
    }

    @Override protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        if (pendingPdf != null) outState.putString("pendingPdf", pendingPdf.getName());
    }

    @Override protected void onDestroy() {
        if (isFinishing()) discardPendingPdf();
        super.onDestroy();
    }

    @Override protected void onActivityResult(
            int requestCode,
            int resultCode,
            Intent data) {
        super.onActivityResult(requestCode, resultCode, data);

        if (requestCode == PDF_SAVE_REQUEST) {
            finishPdfSave(resultCode, data);
            return;
        }

        if (requestCode == FILE_CHOOSER_REQUEST) {
            if (filePathCallback == null) {
                return;
            }

            Uri[] results = null;

            if (resultCode == RESULT_OK) {
                if (data != null && data.getData() != null) {
                    results = new Uri[]{data.getData()};
                } else if (cameraImageUri != null) {
                    results = new Uri[]{cameraImageUri};
                }
            } else if (cameraImageUri != null) {
                try {
                    getContentResolver().delete(
                            cameraImageUri,
                            null,
                            null
                    );
                } catch (Exception ignored) {
                }
            }

            filePathCallback.onReceiveValue(results);
            filePathCallback = null;
            cameraImageUri = null;
        }
    }

    @Override public void onRequestPermissionsResult(
            int requestCode,
            String[] permissions,
            int[] grantResults) {
        super.onRequestPermissionsResult(
                requestCode,
                permissions,
                grantResults
        );

        if (requestCode == LOCATION_REQUEST && geoCallback != null) {
            boolean granted =
                    grantResults.length > 0
                    && grantResults[0] == PackageManager.PERMISSION_GRANTED;

            geoCallback.invoke(
                    geoOrigin,
                    granted,
                    false
            );

            geoCallback = null;
            geoOrigin = null;
        }
    }

    @Override public void onBackPressed() {
        if (webView != null && webView.canGoBack()) {
            webView.goBack();
        } else if (webView != null) {
            webView.loadUrl(HOME_URL);
        }
    }
}
