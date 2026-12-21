package com.womomo8.voxtranslator;

import android.app.Activity;
import android.os.Bundle;
import android.content.Intent;
import android.net.Uri;
import android.view.View;
import android.widget.*;
import java.io.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity {
    static { System.loadLibrary("vox_jni"); }
    private static native String nativeLoad(String path);
    private static native String nativeTranslate(String text);
    private static native void nativeClose();
    private static final int PICK_MODEL = 7;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private TextView status, output;
    private EditText input;
    private Button translate;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().getDecorView().setSystemUiVisibility(
            View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION |
            View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(28,18,28,18);
        root.setBackgroundColor(0xfff4f1e9);

        TextView title = new TextView(this);
        title.setText("VoxNexus 英文→简体中文翻译测试");
        title.setTextSize(26); title.setTextColor(0xff182b26); root.addView(title);

        status = new TextView(this);
        status.setText("尚未加载模型。先导入约346MB的GGUF模型。");
        status.setTextSize(17); root.addView(status);

        Button pick = new Button(this);
        pick.setText("① 导入翻译模型（只需一次）");
        pick.setOnClickListener(v -> {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            i.setType("*/*"); i.addCategory(Intent.CATEGORY_OPENABLE);
            startActivityForResult(i, PICK_MODEL);
        });
        root.addView(pick);

        input = new EditText(this);
        input.setTextSize(20); input.setMinLines(2);
        input.setHint("输入英文，例如：Where is the nearest subway station?");
        root.addView(input);

        Button sample = new Button(this);
        sample.setText("填入测试句");
        sample.setOnClickListener(v -> input.setText(
            "The government announced a new plan to improve public transport and reduce traffic congestion across the city."));
        root.addView(sample);

        translate = new Button(this);
        translate.setText("② 翻译"); translate.setEnabled(false);
        translate.setOnClickListener(v -> runTranslation()); root.addView(translate);

        output = new TextView(this);
        output.setTextSize(21); output.setTextColor(0xff17211e);
        output.setText("中文译文会显示在这里"); output.setPadding(0,18,0,0);
        root.addView(output, new LinearLayout.LayoutParams(-1,0,1));

        TextView note = new TextView(this);
        note.setText("离线运行，不需要网络/API Key。测试版仅验证文字翻译速度和质量。");
        note.setTextSize(14); root.addView(note);
        setContentView(root);
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode,resultCode,data);
        if (requestCode == PICK_MODEL && resultCode == RESULT_OK && data != null) {
            Uri uri = data.getData();
            status.setText("正在复制模型，请稍候…");
            worker.execute(() -> {
                try {
                    File dest = new File(getFilesDir(), "VoxNexus-MT-0.6B-Q4_0.gguf");
                    try (InputStream in = getContentResolver().openInputStream(uri);
                         OutputStream out = new FileOutputStream(dest)) {
                        byte[] b = new byte[1024*1024]; int n;
                        while ((n = in.read(b)) > 0) out.write(b,0,n);
                    }
                    String result = nativeLoad(dest.getAbsolutePath());
                    runOnUiThread(() -> {
                        status.setText(result.equals("OK") ? "模型已加载，可以开始翻译。" : "模型加载失败：" + result);
                        translate.setEnabled(result.equals("OK"));
                    });
                } catch (Exception e) {
                    runOnUiThread(() -> status.setText("导入失败：" + e.getMessage()));
                }
            });
        }
    }

    private void runTranslation() {
        String text = input.getText().toString().trim();
        if (text.isEmpty()) return;
        translate.setEnabled(false); output.setText("正在翻译…");
        worker.execute(() -> {
            long start = System.currentTimeMillis();
            String result = nativeTranslate(text);
            long elapsed = System.currentTimeMillis() - start;
            runOnUiThread(() -> {
                output.setText(result + "

界面总耗时：" + elapsed + " ms");
                translate.setEnabled(true);
            });
        });
    }

    @Override protected void onDestroy() {
        worker.execute(MainActivity::nativeClose);
        worker.shutdown();
        super.onDestroy();
    }
}
