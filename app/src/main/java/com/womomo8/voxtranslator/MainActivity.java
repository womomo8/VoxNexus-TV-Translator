package com.womomo8.voxtranslator;

import android.app.Activity;
import android.os.Bundle;
import android.os.Environment;
import android.Manifest;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.view.View;
import android.widget.*;
import android.text.InputType;
import android.view.inputmethod.InputMethodManager;
import android.app.AlertDialog;

import java.io.*;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;
import java.util.Locale;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import com.google.android.gms.tasks.Tasks;
import com.google.mlkit.nl.languageid.LanguageIdentification;
import com.google.mlkit.nl.languageid.LanguageIdentifier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity {

    static {
        System.loadLibrary("vox_jni");
    }

    private static native String nativeLoad(String path);

    private static native String[] nativeGetLanguages();

    private static native String nativeTranslate(
        String text,
        String sourceLanguage,
        String targetLanguage,
        MainActivity callbackTarget
    );

    private static native void nativeCancel();

    private static native void nativeClose();

    private static final int PICK_MODEL = 7;
    private static final int REQUEST_STORAGE = 8;

    private static final long TRANSLATION_TIMEOUT = 180000;

    private static final ExecutorService worker =
        Executors.newSingleThreadExecutor();

    private final Handler mainHandler =
        new Handler(Looper.getMainLooper());

    private TextView status;
    private TextView output;

    private EditText input;

    private Button translate;
    private Button cancelTranslate;
    private Button downloadModel;
    private Button sourceLanguageButton;
    private Button targetLanguageButton;

    private volatile String selectedSourceLanguage = "";
    private volatile String selectedTargetLanguage = "";
    private volatile boolean nativeCallStarted = false;

    private static final String MODEL_URL =
        "https://github.com/womomo8/VoxNexus-TV-Translator/releases/download/model-v1.0/VoxNexus-MT-0.6B-Q4_0.gguf";

    private static final String MODEL_SHA256 =
        "8e5bb02399d158d5d4ddf0f9a705115b60d8c2af4f301de43d2bcea7e2b9cd97";

    private ScrollView outputScroll;

    private volatile boolean translationRunning = false;
    private volatile boolean modelLoaded = false;
    private volatile boolean exitRequested = false;

    private volatile boolean cancelRequested = false;

    // Distinguish the 180-second timeout from a manual cancellation.
    private volatile boolean timeoutTriggered = false;

    private volatile boolean firstProgressReceived = false;

    private volatile int translationId = 0;

    private volatile long translationStartedAt = 0;

    private Runnable timeoutTask;
    private Runnable waitingTask;

    @Override
    public void onCreate(Bundle state) {
        super.onCreate(state);

        getWindow().getDecorView().setSystemUiVisibility(
            View.SYSTEM_UI_FLAG_FULLSCREEN |
            View.SYSTEM_UI_FLAG_HIDE_NAVIGATION |
            View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
        );

        LinearLayout root = new LinearLayout(this);

        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(28, 18, 28, 18);
        root.setBackgroundColor(0xfff4f1e9);

        TextView title = new TextView(this);

        title.setText("VoxNexus 英文→简体中文翻译测试");
        title.setTextSize(26);
        title.setTextColor(0xff182b26);

        root.addView(title);

        status = new TextView(this);

        status.setText("尚未加载模型。请选择模型文件。");
        status.setTextSize(17);

        root.addView(status);

        downloadModel = new Button(this);
        downloadModel.setText("① 在线下载 VoxNexus 模型");
        downloadModel.setOnClickListener(
            v -> downloadModelFromRelease()
        );
        root.addView(downloadModel);

        Button pick = new Button(this);
        pick.setText("② 选择本地模型（内部存储 / U盘）");
        pick.setOnClickListener(
            v -> openPicker(Intent.ACTION_OPEN_DOCUMENT)
        );
        root.addView(pick);

        input = new EditText(this);
        input.setId(View.generateViewId());

        input.setTextSize(20);
        input.setMinLines(2);
        input.setInputType(
            InputType.TYPE_CLASS_TEXT |
            InputType.TYPE_TEXT_FLAG_MULTI_LINE
        );
        input.setFocusable(true);
        input.setFocusableInTouchMode(true);
        input.setLongClickable(true);
        input.setShowSoftInputOnFocus(true);

        input.setHint(
            "输入英文，例如：Where is the nearest subway station?"
        );

        pick.setId(View.generateViewId());
        pick.setNextFocusDownId(input.getId());

        input.setNextFocusUpId(pick.getId());

        input.setOnFocusChangeListener((v, hasFocus) -> {
            if (hasFocus) {
                input.post(() -> {
                    if (!input.hasFocus()) {
                        return;
                    }

                    InputMethodManager imm =
                        (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);

                    if (imm != null) {
                        imm.showSoftInput(
                            input,
                            InputMethodManager.SHOW_IMPLICIT
                        );
                    }
                });
            }
        });

        input.setOnClickListener(v -> {
            input.requestFocus();

            InputMethodManager imm =
                (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);

            if (imm != null) {
                imm.showSoftInput(
                    input,
                    InputMethodManager.SHOW_IMPLICIT
                );
            }
        });

        root.addView(input);

        sourceLanguageButton = new Button(this);
        sourceLanguageButton.setText("源语言：自动识别");
        sourceLanguageButton.setOnClickListener(
            v -> showLanguagePicker(true)
        );
        root.addView(sourceLanguageButton);

        targetLanguageButton = new Button(this);
        targetLanguageButton.setText("目标语言：跟随系统语言");
        targetLanguageButton.setOnClickListener(
            v -> showLanguagePicker(false)
        );
        root.addView(targetLanguageButton);

        translate = new Button(this);
        translate.setId(View.generateViewId());

        translate.setText("③ 翻译");
        translate.setEnabled(false);

        translate.setOnClickListener(
            v -> runTranslation()
        );

        root.addView(translate);

        cancelTranslate = new Button(this);
        cancelTranslate.setId(View.generateViewId());
        translate.setNextFocusDownId(cancelTranslate.getId());
        cancelTranslate.setNextFocusUpId(translate.getId());

        cancelTranslate.setText("取消翻译");
        cancelTranslate.setEnabled(false);
        cancelTranslate.setVisibility(View.GONE);

        cancelTranslate.setOnClickListener(
            v -> cancelCurrentTranslation()
        );

        root.addView(cancelTranslate);

        outputScroll = new ScrollView(this);
        outputScroll.setFillViewport(true);

        output = new TextView(this);
        output.setTextSize(21);
        output.setTextColor(0xff17211e);
        output.setText("中文译文会显示在这里");
        output.setPadding(0, 18, 0, 0);

        outputScroll.addView(
            output,
            new ScrollView.LayoutParams(-1, -2)
        );

        root.addView(
            outputScroll,
            new LinearLayout.LayoutParams(-1, 0, 1)
        );

        TextView note = new TextView(this);

        note.setText(
            "离线运行，不需要网络/API Key。" +
            "测试版仅验证文字翻译速度和质量。" +
            "单次翻译最长等待180秒。"
        );

        note.setTextSize(14);
        root.addView(note);

        setContentView(root);

        autoLoadSavedModel();
    }

    private void requestStorageAndScan() {
        if (android.os.Build.VERSION.SDK_INT >= 23 &&
            checkSelfPermission(
                Manifest.permission.READ_EXTERNAL_STORAGE
            ) != PackageManager.PERMISSION_GRANTED) {

            requestPermissions(
                new String[]{
                    Manifest.permission.READ_EXTERNAL_STORAGE
                },
                REQUEST_STORAGE
            );

        } else {
            scanDownload();
        }
    }

    @Override
    public void onRequestPermissionsResult(
        int requestCode,
        String[] permissions,
        int[] results
    ) {
        super.onRequestPermissionsResult(
            requestCode,
            permissions,
            results
        );

        if (requestCode == REQUEST_STORAGE) {
            if (results.length > 0 &&
                results[0] == PackageManager.PERMISSION_GRANTED) {

                scanDownload();

            } else {
                status.setText(
                    "未获得存储读取权限。仍可使用文件选择器导入。"
                );
            }
        }
    }

    private void scanDownload() {
        File dir = Environment.getExternalStoragePublicDirectory(
            Environment.DIRECTORY_DOWNLOADS
        );

        if (dir == null || !dir.isDirectory()) {
            status.setText(
                "没有找到 Download 下载目录，请使用文件选择器。"
            );
            return;
        }

        File[] files = dir.listFiles((d, name) ->
            name.toLowerCase(Locale.ROOT).endsWith(".gguf")
        );

        if (files == null || files.length == 0) {
            status.setText(
                "Download 目录没有找到 GGUF 文件，" +
                "请检查文件位置或使用 U盘入口。"
            );
            return;
        }

        if (files.length == 1) {
            confirmImport(files[0]);
            return;
        }

        String[] names = new String[files.length];

        for (int i = 0; i < files.length; i++) {
            names[i] = files[i].getName();
        }

        new AlertDialog.Builder(this)
            .setTitle("发现多个 GGUF 模型")
            .setItems(names, (dialog, which) ->
                confirmImport(files[which])
            )
            .setNegativeButton("取消", null)
            .show();
    }

    private void confirmImport(File file) {
        long size = file.length() / (1024 * 1024);

        new AlertDialog.Builder(this)
            .setTitle("确认导入模型")
            .setMessage(
                "文件：" + file.getName() +
                "\n大小：" + size + " MB\n\n是否导入？"
            )
            .setPositiveButton("导入", (dialog, which) -> {
                worker.execute(() -> {
                    try {
                        importAndLoad(new FileInputStream(file));

                    } catch (Exception e) {
                        showError(
                            "读取文件失败：" + e.getMessage()
                        );
                    }
                });
            })
            .setNegativeButton("取消", null)
            .show();
    }

    private void openPicker(String action) {
        try {
            Intent intent = new Intent(action);
            intent.setType("*/*");
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            startActivityForResult(intent, PICK_MODEL);

        } catch (Exception e) {
            status.setText(
                "无法打开文件选择器：" + e.getMessage()
            );
        }
    }

    @Override
    protected void onActivityResult(
        int requestCode,
        int resultCode,
        Intent data
    ) {
        super.onActivityResult(
            requestCode,
            resultCode,
            data
        );

        if (requestCode == PICK_MODEL &&
            resultCode == RESULT_OK &&
            data != null) {

            Uri uri = data.getData();

            if (uri == null) {
                status.setText(
                    "没有取得文件地址，请重新选择。"
                );
                return;
            }

            try {
                getContentResolver().takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                );

            } catch (Exception ignored) {
                // Some file pickers do not provide persistent permission.
            }

            status.setText(
                "正在读取模型文件，请稍候……"
            );

            worker.execute(() -> {
                try {
                    InputStream in =
                        getContentResolver().openInputStream(uri);

                    if (in == null) {
                        throw new IOException(
                            "无法打开所选文件"
                        );
                    }

                    importAndLoad(in);

                } catch (Exception e) {
                    showError(
                        "导入失败：" + e.getMessage()
                    );
                }
            });
        }
    }

    private void autoLoadSavedModel() {
        File modelFile = new File(
            getFilesDir(),
            "VoxNexus-MT-0.6B-Q4_0.gguf"
        );

        if (!modelFile.exists() ||
            modelFile.length() < 1024 * 1024) {

            status.setText(
                "尚未找到本地模型，请先导入模型文件。"
            );
            return;
        }

        status.setText(
            "发现本地模型，正在自动加载……"
        );

        worker.execute(() -> {
            String result;

            try {
                result = nativeLoad(
                    modelFile.getAbsolutePath()
                );
            } catch (Exception e) {
                result = "自动加载异常：" + e.getMessage();
            }

            final String loadResult = result;

            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) {
                    return;
                }

                modelLoaded = "OK".equals(loadResult);

                status.setText(
                    modelLoaded
                        ? "本地模型已自动加载，可以开始翻译。"
                        : "模型自动加载失败：" + loadResult
                );

                translate.setEnabled(modelLoaded);
            });
        });
    }

    private void importAndLoad(InputStream in) throws Exception {
        File dest = new File(
            getFilesDir(),
            "VoxNexus-MT-0.6B-Q4_0.gguf"
        );

        File temp = new File(
            getFilesDir(),
            "VoxNexus-MT-0.6B-Q4_0.gguf.importing"
        );

        File backup = new File(
            getFilesDir(),
            "VoxNexus-MT-0.6B-Q4_0.gguf.import.backup"
        );

        boolean oldModelBackedUp = false;
        boolean newModelInstalled = false;
        boolean engineClosed = false;

        runOnUiThread(() -> {
            if (isFinishing() || isDestroyed()) {
                return;
            }

            status.setText("正在复制模型，请耐心等待……");
        });

        try {
            if (backup.exists()) {
                if (!modelLoaded) {
                    throw new IOException(
                        "发现上次导入留下的备份文件，当前模型尚未成功加载。为避免丢失旧模型，已停止导入。"
                    );
                }

                if (!backup.delete()) {
                    throw new IOException(
                        "无法清理旧模型备份文件，已停止导入。"
                    );
                }
            }

            if (temp.exists() && !temp.delete()) {
                throw new IOException("无法清理上次未完成的临时文件。");
            }

            try (
                OutputStream out = new FileOutputStream(temp)
            ) {
                byte[] buffer = new byte[1024 * 1024];
                int n;

                while ((n = in.read(buffer)) != -1) {
                    out.write(buffer, 0, n);
                }

                out.flush();
            }

            if (temp.length() < 1024 * 1024) {
                throw new IOException(
                    "模型文件太小，可能没有完整复制。"
                );
            }

            byte[] magic = new byte[4];

            try (InputStream check = new FileInputStream(temp)) {
                if (check.read(magic) != 4 ||
                    magic[0] != 'G' ||
                    magic[1] != 'G' ||
                    magic[2] != 'U' ||
                    magic[3] != 'F') {

                    throw new IOException(
                        "文件格式不正确，不是有效的 GGUF 模型文件。"
                    );
                }
            }

            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) {
                    return;
                }

                status.setText("文件检查通过，正在安全切换模型……");
            });

            if (modelLoaded) {
                nativeClose();
                modelLoaded = false;
                engineClosed = true;
            }

            if (dest.exists()) {
                if (!dest.renameTo(backup)) {
                    throw new IOException("无法备份原模型，已取消导入。");
                }

                oldModelBackedUp = true;
            }

            if (!temp.renameTo(dest)) {
                throw new IOException("无法将新模型保存到正式位置。");
            }

            newModelInstalled = true;

            String result = nativeLoad(dest.getAbsolutePath());

            if (!"OK".equals(result)) {
                throw new IOException("新模型加载失败：" + result);
            }

            modelLoaded = true;

            boolean backupCleanupFailed =
                backup.exists() && !backup.delete();

            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) {
                    return;
                }

                status.setText(
                    backupCleanupFailed
                        ? "模型已导入并加载成功，但旧备份文件清理失败。"
                        : "模型已安全导入并加载，可以开始翻译。"
                );
                translate.setEnabled(true);
            });

        } catch (Exception e) {
            boolean tempCleanupFailed =
                temp.exists() && !temp.delete();

            String recoveryMessage = "";

            try {
                if (newModelInstalled) {
                    nativeClose();

                    if (dest.exists() && !dest.delete()) {
                        throw new IOException("无法删除加载失败的新模型文件。");
                    }
                }

                if (oldModelBackedUp) {
                    if (!backup.renameTo(dest)) {
                        throw new IOException("原模型备份恢复失败，备份文件仍保留。");
                    }

                    String oldResult = nativeLoad(dest.getAbsolutePath());
                    modelLoaded = "OK".equals(oldResult);

                    if (!modelLoaded) {
                        throw new IOException(
                            "原模型文件已恢复，但重新加载失败：" + oldResult
                        );
                    }

                    recoveryMessage = "原模型已恢复，可以继续使用。";

                } else if (engineClosed && dest.exists()) {
                    String oldResult = nativeLoad(dest.getAbsolutePath());
                    modelLoaded = "OK".equals(oldResult);

                    recoveryMessage = modelLoaded
                        ? "原模型已重新加载。"
                        : "原模型仍在，但重新加载失败：" + oldResult;
                }

            } catch (Exception recoveryError) {
                modelLoaded = false;
                recoveryMessage =
                    "恢复过程出现问题：" + recoveryError.getMessage();
            }

            final boolean loaded = modelLoaded;
            final String message =
                e.getMessage() +
                (recoveryMessage.isEmpty()
                    ? ""
                    : "\n" + recoveryMessage) +
                (tempCleanupFailed
                    ? "\n临时导入文件清理失败，请检查存储空间。"
                    : "");

            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) {
                    return;
                }

                status.setText("导入失败：" + message);
                translate.setEnabled(loaded);
            });

            throw new IOException(message, e);

        } finally {
            try {
                in.close();
            } catch (IOException ignored) {
                // 输入流关闭失败，不覆盖原来的导入结果。
            }
        }
    }
     private void downloadModelFromRelease() {
        if (translationRunning) {
            status.setText("请先结束当前翻译，再下载模型。");
            return;
        }

        downloadModel.setEnabled(false);
        translate.setEnabled(false);
        status.setText("正在连接 GitHub，准备下载模型……");

        worker.execute(() -> {
            File target = new File(
                getFilesDir(),
                "VoxNexus-MT-0.6B-Q4_0.gguf"
            );

            File temp = new File(
                getFilesDir(),
                "VoxNexus-MT-0.6B-Q4_0.gguf.download"
            );

            File backup = new File(
                getFilesDir(),
                "VoxNexus-MT-0.6B-Q4_0.gguf.backup"
            );

            HttpURLConnection connection = null;
            boolean oldModelBackedUp = false;

            try {
                URL url = new URL(MODEL_URL);
                connection = (HttpURLConnection) url.openConnection();
                connection.setInstanceFollowRedirects(true);
                connection.setConnectTimeout(60000);
                connection.setReadTimeout(180000);
                connection.setRequestProperty(
                    "User-Agent",
                    "VoxNexus-TV-Translator"
                );

                int response = connection.getResponseCode();

                if (response != HttpURLConnection.HTTP_OK) {
                    throw new IOException(
                        "GitHub 下载失败，HTTP " + response
                    );
                }

                long total = connection.getContentLengthLong();
                long downloaded = 0;
                long lastUpdate = 0;

                try (
                    InputStream in = new BufferedInputStream(
                        connection.getInputStream()
                    );
                    OutputStream out = new BufferedOutputStream(
                        new FileOutputStream(temp)
                    )
                ) {
                    byte[] buffer = new byte[1024 * 1024];
                    int count;

                    while ((count = in.read(buffer)) != -1) {
                        out.write(buffer, 0, count);
                        downloaded += count;

                        if (downloaded - lastUpdate >= 1024 * 1024) {
                            lastUpdate = downloaded;

                            final long current = downloaded;
                            final long expected = total;

                            runOnUiThread(() -> {
                                if (isFinishing() || isDestroyed()) {
                                    return;
                                }

                                String progress =
                                    current / (1024 * 1024) + " MB";

                                if (expected > 0) {
                                    int percent = (int) (
                                        current * 100 / expected
                                    );

                                    progress += " / " +
                                        expected / (1024 * 1024) +
                                        " MB（" + percent + "%）";
                                }

                                status.setText(
                                    "正在下载模型：" + progress
                                );
                            });
                        }
                    }
                }

                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) {
                        return;
                    }

                    status.setText("下载完成，正在检查模型完整性……");
                });

                MessageDigest digest =
                    MessageDigest.getInstance("SHA-256");

                try (InputStream in = new FileInputStream(temp)) {
                    byte[] buffer = new byte[1024 * 1024];
                    int count;

                    while ((count = in.read(buffer)) != -1) {
                        digest.update(buffer, 0, count);
                    }
                }

                StringBuilder hash = new StringBuilder();

                for (byte b : digest.digest()) {
                    hash.append(String.format(
                        Locale.ROOT,
                        "%02x",
                        b & 0xff
                    ));
                }

                if (!MODEL_SHA256.equals(hash.toString())) {
                    throw new IOException(
                        "SHA-256 校验失败，下载文件不完整。"
                    );
                }

                if (backup.exists()) {
                    if (!modelLoaded) {
                        throw new IOException(
                            "发现上次遗留的模型备份。为避免丢失旧模型，已停止更新。"
                        );
                    }

                    if (!backup.delete()) {
                        throw new IOException(
                            "无法清理旧备份文件，已停止更新。"
                        );
                    }
                }

                if (modelLoaded) {
                    nativeClose();
                    modelLoaded = false;
                }

                if (target.exists()) {
                    if (!target.renameTo(backup)) {
                        throw new IOException("无法备份原模型。");
                    }
                    oldModelBackedUp = true;
                }

                if (!temp.renameTo(target)) {
                    throw new IOException("无法保存下载好的模型。");
                }

                String result = nativeLoad(
                    target.getAbsolutePath()
                );

                if (!"OK".equals(result)) {
                    nativeClose();

                    if (target.exists() && !target.delete()) {
                        throw new IOException(
                            "新模型加载失败，而且无法删除新模型文件。"
                        );
                    }

                    throw new IOException(
                        "新模型加载失败：" + result
                    );
                }

                modelLoaded = true;

                boolean backupCleanupFailed =
                    backup.exists() && !backup.delete();

                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) {
                        return;
                    }

                    status.setText(
                        backupCleanupFailed
                            ? "模型下载、校验和加载成功，但旧备份文件清理失败。"
                            : "模型下载、校验和加载全部成功，可以开始翻译。"
                    );
                    translate.setEnabled(true);
                    downloadModel.setEnabled(true);
                });

            } catch (Exception e) {
                boolean tempCleanupFailed =
                    temp.exists() && !temp.delete();

                String recoveryMessage = "";

                if (oldModelBackedUp && backup.exists()) {
                    try {
                        if (target.exists() && !target.delete()) {
                            throw new IOException(
                                "无法删除未成功加载的新模型文件。"
                            );
                        }

                        if (!backup.renameTo(target)) {
                            throw new IOException(
                                "原模型备份恢复失败，备份文件仍保留。"
                            );
                        }

                        String oldResult = nativeLoad(
                            target.getAbsolutePath()
                        );

                        modelLoaded = "OK".equals(oldResult);

                        if (!modelLoaded) {
                            throw new IOException(
                                "原模型文件已恢复，但重新加载失败：" +
                                oldResult
                            );
                        }

                        recoveryMessage = "原模型已恢复，可以继续使用。";

                    } catch (Exception recoveryError) {
                        modelLoaded = false;
                        recoveryMessage =
                            "恢复过程出现问题：" +
                            recoveryError.getMessage() +
                            (backup.exists()
                                ? " 原模型备份仍保留，请勿删除。"
                                : "");
                    }
                }

                else if (!modelLoaded && target.exists()) {
                    try {
                        String oldResult = nativeLoad(
                            target.getAbsolutePath()
                        );

                        modelLoaded = "OK".equals(oldResult);

                        if (!modelLoaded) {
                            throw new IOException(
                                "原模型仍在，但重新加载失败：" +
                                oldResult
                            );
                        }

                        recoveryMessage =
                            "原模型仍在原位置，已重新加载。";

                    } catch (Exception recoveryError) {
                        modelLoaded = false;
                        recoveryMessage =
                            "原模型重新加载失败：" +
                            recoveryError.getMessage();
                    }
                }

                final boolean loaded = modelLoaded;
                final String message =
                    e.getMessage() +
                    (recoveryMessage.isEmpty()
                        ? ""
                        : "\n" + recoveryMessage) +
                    (tempCleanupFailed
                        ? "\n临时下载文件清理失败，请检查存储空间。"
                        : "");

                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) {
                        return;
                    }

                    status.setText(
                        "模型更新失败：" + message
                    );
                    translate.setEnabled(loaded);
                    downloadModel.setEnabled(true);
                });

            } finally {
                if (connection != null) {
                    connection.disconnect();
                }
            }
        });
    }

    private void showError(String message) {
        runOnUiThread(() -> {
            if (isFinishing() || isDestroyed()) {
                return;
            }

            status.setText(message);
        });
    }

    // Called by JNI on the native translation worker thread.
    public void onNativeProgress(String partial) {
        firstProgressReceived = true;

        final int callbackId = translationId;

        runOnUiThread(() -> {
            if (isFinishing() || isDestroyed()) {
                return;
            }

            if (!translationRunning) {
                return;
            }

            if (translationId != callbackId) {
                return;
            }

            if (cancelRequested) {
                return;
            }

            output.setText(
                "正在生成中文译文：\n\n" + partial
            );

            status.setText(
                "已经收到中文译文，正在继续生成……"
            );

            outputScroll.post(
                () -> outputScroll.fullScroll(
                    View.FOCUS_DOWN
                )
            );
        });
    }

    private void updateLanguageButtonLabels() {
        if (sourceLanguageButton != null) {
            sourceLanguageButton.setText(
                selectedSourceLanguage.isEmpty()
                    ? "源语言：自动识别"
                    : "源语言：" + languageDisplayName(selectedSourceLanguage)
            );
        }

        if (targetLanguageButton != null) {
            targetLanguageButton.setText(
                selectedTargetLanguage.isEmpty()
                    ? "目标语言：跟随系统（" +
                        languageDisplayName(getSystemLanguageTag()) + "）"
                    : "目标语言：" + languageDisplayName(selectedTargetLanguage)
            );
        }
    }

    private Locale getSystemLocale() {
        try {
            if (android.os.Build.VERSION.SDK_INT >= 24) {
                Locale locale = getResources()
                    .getConfiguration()
                    .getLocales()
                    .get(0);

                if (locale != null) {
                    return locale;
                }
            }
        } catch (Exception ignored) {
        }

        return Locale.getDefault();
    }

    private String getSystemLanguageTag() {
        Locale locale = getSystemLocale();

        if ("zh".equalsIgnoreCase(locale.getLanguage())) {
            String country = locale.getCountry();

            if ("TW".equalsIgnoreCase(country) ||
                "HK".equalsIgnoreCase(country) ||
                "MO".equalsIgnoreCase(country)) {
                return "zh-Hant";
            }

            return "zh-Hans";
        }

        return locale.toLanguageTag();
    }

    private String languageDisplayName(String code) {
        if (code == null || code.isEmpty()) {
            return "未知语言";
        }

        Locale locale = Locale.forLanguageTag(code);
        String name = locale.getDisplayName(Locale.CHINESE);

        if (name == null || name.isEmpty()) {
            return code;
        }

        return name + "（" + code + "）";
    }

    private List<String> getModelLanguages() {
        String[] values = nativeGetLanguages();

        List<String> languages = new ArrayList<>();

        if (values == null) {
            return languages;
        }

        for (String value : values) {
            if (value != null && !value.trim().isEmpty()) {
                String code = value.trim();

                if (!languages.contains(code)) {
                    languages.add(code);
                }
            }
        }

        return languages;
    }

    private String findSupportedLanguage(
        String requested,
        List<String> supported
    ) {
        if (requested == null || requested.trim().isEmpty()) {
            return null;
        }

        String wanted = requested.trim();

        for (String code : supported) {
            if (code.equalsIgnoreCase(wanted)) {
                return code;
            }
        }

        Locale requestedLocale = Locale.forLanguageTag(wanted);
        String language = requestedLocale.getLanguage();

        if (language.isEmpty()) {
            return null;
        }

        if ("zh".equalsIgnoreCase(language)) {
            String script = requestedLocale.getScript();

            if (script.isEmpty()) {
                script = "Hans";
            }

            for (String code : supported) {
                Locale candidate = Locale.forLanguageTag(code);

                if ("zh".equalsIgnoreCase(candidate.getLanguage()) &&
                    script.equalsIgnoreCase(candidate.getScript())) {
                    return code;
                }
            }

            for (String code : supported) {
                Locale candidate = Locale.forLanguageTag(code);

                if ("zh".equalsIgnoreCase(candidate.getLanguage()) &&
                    candidate.getScript().isEmpty()) {
                    return code;
                }
            }

            return null;
        }

        for (String code : supported) {
            Locale candidate = Locale.forLanguageTag(code);

            if (language.equalsIgnoreCase(candidate.getLanguage())) {
                return code;
            }
        }

        return null;
    }

    private void showLanguagePicker(boolean source) {
        if (!modelLoaded) {
            Toast.makeText(
                this,
                "请先加载模型，再选择语言。",
                Toast.LENGTH_SHORT
            ).show();
            return;
        }

        if (translationRunning) {
            Toast.makeText(
                this,
                "翻译过程中不能修改语言。",
                Toast.LENGTH_SHORT
            ).show();
            return;
        }

        status.setText("正在读取模型支持的语言……");

        worker.execute(() -> {
            List<String> languages;

            try {
                languages = getModelLanguages();

            } catch (Exception e) {
                showError("读取模型语言失败：" + e.getMessage());
                return;
            }

            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) {
                    return;
                }

                if (languages.isEmpty()) {
                    status.setText("没有读取到模型支持的语言。");
                    return;
                }

                List<String> codes = new ArrayList<>();
                List<String> labels = new ArrayList<>();

                codes.add("");

                labels.add(
                    source
                        ? "自动识别输入语言"
                        : "跟随系统语言：" +
                            languageDisplayName(getSystemLanguageTag())
                );

                for (String code : languages) {
                    codes.add(code);
                    labels.add(languageDisplayName(code));
                }

                new AlertDialog.Builder(this)
                    .setTitle(source ? "选择源语言" : "选择目标语言")
                    .setItems(
                        labels.toArray(new String[0]),
                        (dialog, which) -> {
                            if (source) {
                                selectedSourceLanguage = codes.get(which);
                            } else {
                                selectedTargetLanguage = codes.get(which);
                            }

                            updateLanguageButtonLabels();
                            status.setText("语言设置已更新。");
                        }
                    )
                    .setNegativeButton("取消", null)
                    .show();
            });
        });
    }

    private String detectSourceLanguage(String text) throws Exception {
        LanguageIdentifier identifier =
            LanguageIdentification.getClient();

        try {
            String detected = Tasks.await(
                identifier.identifyLanguage(text),
                30,
                TimeUnit.SECONDS
            );

            if (detected == null ||
                detected.isEmpty() ||
                "und".equalsIgnoreCase(detected)) {
                throw new IOException(
                    "无法识别输入文本的语言，请手动选择源语言。"
                );
            }

            if ("zh".equalsIgnoreCase(detected)) {
                Locale locale = getSystemLocale();
                String country = locale.getCountry();

                if ("TW".equalsIgnoreCase(country) ||
                    "HK".equalsIgnoreCase(country) ||
                    "MO".equalsIgnoreCase(country)) {
                    return "zh-Hant";
                }

                return "zh-Hans";
            }

            return detected;

        } finally {
            identifier.close();
        }
    }

    private void cancelCurrentTranslation() {
        if (!translationRunning) {
            return;
        }

        cancelRequested = true;
        cancelTranslate.setEnabled(false);

        status.setText(
            "正在请求引擎停止翻译……"
        );

        if (nativeCallStarted) {
            nativeCancel();
        }
    }

    private void runTranslation() {
        if (translationRunning || !modelLoaded) {
            return;
        }

        String text = input.getText().toString().trim();

        if (text.isEmpty()) {
            status.setText("请先输入需要翻译的文字。");
            return;
        }

        translationRunning = true;
        cancelRequested = false;
        timeoutTriggered = false;
        nativeCallStarted = false;
        firstProgressReceived = false;

        final int currentId = ++translationId;

        translationStartedAt =
            SystemClock.elapsedRealtime();

        translate.setEnabled(false);
        downloadModel.setEnabled(false);
        sourceLanguageButton.setEnabled(false);
        targetLanguageButton.setEnabled(false);

        cancelTranslate.setEnabled(true);
        cancelTranslate.setVisibility(View.VISIBLE);

        output.setText(
            "正在准备翻译并检查模型支持的语言……"
        );

        status.setText(
            "正在识别源语言并检查目标语言……"
        );

        waitingTask = new Runnable() {
            @Override
            public void run() {
                if (!translationRunning ||
                    translationId != currentId ||
                    firstProgressReceived ||
                    cancelRequested) {
                    return;
                }

                long seconds =
                    (
                        SystemClock.elapsedRealtime() -
                        translationStartedAt
                    ) / 1000;

                status.setText(
                    "正在等待模型生成译文……已等待 " +
                    seconds + " 秒"
                );

                mainHandler.postDelayed(
                    this,
                    1000
                );
            }
        };

        mainHandler.postDelayed(
            waitingTask,
            1000
        );

        timeoutTask = () -> {
            if (translationRunning &&
                translationId == currentId) {

                timeoutTriggered = true;
                cancelRequested = true;

                cancelTranslate.setEnabled(false);

                status.setText(
                    "翻译超过180秒，正在请求停止……"
                );

                if (nativeCallStarted) {
                    nativeCancel();
                }
            }
        };

        mainHandler.postDelayed(
            timeoutTask,
            TRANSLATION_TIMEOUT
        );

        worker.execute(() -> {
            long start = SystemClock.elapsedRealtime();

            String result;

            try {
                if (!modelLoaded) {
                    throw new IOException("模型尚未加载。");
                }

                List<String> supported = getModelLanguages();

                if (supported.isEmpty()) {
                    throw new IOException(
                        "无法取得模型支持的语言列表。"
                    );
                }

                if (cancelRequested) {
                    throw new IOException("翻译已取消。");
                }

                String sourceCode;

                if (selectedSourceLanguage.isEmpty()) {
                    runOnUiThread(() -> {
                        if (!isFinishing() && !isDestroyed()) {
                            status.setText("正在自动识别源语言……");
                        }
                    });

                    String detected = detectSourceLanguage(text);

                    sourceCode = findSupportedLanguage(
                        detected,
                        supported
                    );

                } else {
                    sourceCode = findSupportedLanguage(
                        selectedSourceLanguage,
                        supported
                    );
                }

                if (sourceCode == null) {
                    throw new IOException(
                        "当前模型不支持所选或识别到的源语言，" +
                        "请手动选择模型支持的源语言。"
                    );
                }

                String targetRequested =
                    selectedTargetLanguage.isEmpty()
                        ? getSystemLanguageTag()
                        : selectedTargetLanguage;

                String targetCode = findSupportedLanguage(
                    targetRequested,
                    supported
                );

                if (targetCode == null) {
                    throw new IOException(
                        "当前模型不支持目标语言：" +
                        targetRequested +
                        "。请在目标语言设置中选择模型支持的语言。"
                    );
                }

                if (cancelRequested) {
                    throw new IOException("翻译已取消。");
                }

                final String finalSource = sourceCode;
                final String finalTarget = targetCode;

                runOnUiThread(() -> {
                    if (!isFinishing() && !isDestroyed()) {
                        status.setText(
                            "源语言：" +
                            languageDisplayName(finalSource) +
                            "；目标语言：" +
                            languageDisplayName(finalTarget) +
                            "。正在翻译……"
                        );
                    }
                });

                if (cancelRequested) {
                    throw new IOException("翻译已取消。");
                }

                nativeCallStarted = true;

                if (cancelRequested) {
                    throw new IOException("翻译已取消。");
                }

                result = nativeTranslate(
                    text,
                    sourceCode,
                    targetCode,
                    this
                );

                if (result == null || result.isEmpty()) {
                    result = "翻译失败：引擎没有返回结果。";
                }

            } catch (Exception e) {
                result = e.getMessage();

                if (result == null || result.isEmpty()) {
                    result = "翻译失败：" +
                        e.getClass().getSimpleName();
                }

                if (!result.startsWith("翻译已取消") &&
                    !result.startsWith("翻译失败")) {
                    result = "翻译失败：" + result;
                }

            } finally {
                nativeCallStarted = false;
            }

            long elapsed =
                SystemClock.elapsedRealtime() - start;

            final String finalResult = result;
            final long finalElapsed = elapsed;

            mainHandler.removeCallbacks(timeoutTask);
            mainHandler.removeCallbacks(waitingTask);

            runOnUiThread(() -> {
                if (isFinishing() ||
                    isDestroyed() ||
                    translationId != currentId) {
                    return;
                }

                translationRunning = false;
                nativeCallStarted = false;

                cancelTranslate.setEnabled(false);
                cancelTranslate.setVisibility(View.GONE);

                translate.setEnabled(modelLoaded);
                downloadModel.setEnabled(true);
                sourceLanguageButton.setEnabled(true);
                targetLanguageButton.setEnabled(true);

                output.setText(
                    finalResult +
                    "\n\n界面总耗时：" +
                    finalElapsed +
                    " ms"
                );

                outputScroll.post(
                    () -> outputScroll.fullScroll(
                        View.FOCUS_DOWN
                    )
                );

                if (timeoutTriggered) {
                    status.setText(
                        "已达到180秒保护上限。诊断信息已显示在下方。"
                    );

                } else if (cancelRequested) {
                    status.setText("翻译已取消。");

                } else if (finalResult.startsWith("翻译失败")) {
                    status.setText("翻译失败，请查看详细信息。");

                } else {
                    status.setText("本次翻译已结束。");
                }
            });
        });
    }

    @Override
    public void onBackPressed() {
        if (exitRequested) {
            return;
        }

        exitRequested = true;

        status.setText("正在停止翻译并释放模型，请稍候……");
        translate.setEnabled(false);
        cancelTranslate.setEnabled(false);

        if (translationRunning) {
            cancelRequested = true;

            if (nativeCallStarted) {
                nativeCancel();
            }
        }

        worker.execute(() -> {
            nativeClose();

            runOnUiThread(() -> {
                modelLoaded = false;
                finish();

                android.os.Process.killProcess(
                    android.os.Process.myPid()
                );
            });
        });
    }

    @Override
    protected void onDestroy() {
        mainHandler.removeCallbacksAndMessages(null);

        if (!exitRequested) {
            if (translationRunning && nativeCallStarted) {
                nativeCancel();
            }

            worker.execute(
                MainActivity::nativeClose
            );
        }

        super.onDestroy();
    }
}   
