package com.fongmi.android.tv.subtitle;

import java.io.File;
import java.util.ArrayDeque;
import java.util.Locale;
import java.util.Objects;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

final class RealtimeSubtitleTranslator {

    interface Listener {
        void onResult(String text);
    }

    static final String TARGET_LANGUAGE = "zh-Hans";

    private static final int QUEUE_CAPACITY = 3;

    private final ArrayDeque<TranslationTask> queue =
            new ArrayDeque<>(QUEUE_CAPACITY);

    private final Object queueLock = new Object();

    private final AtomicInteger generation = new AtomicInteger();

    private final ExecutorService worker =
            Executors.newSingleThreadExecutor(r -> {
                Thread thread = new Thread(
                        r, "realtime-subtitle-translation");
                thread.setPriority(Thread.NORM_PRIORITY - 1);
                return thread;
            });

    private volatile boolean released;

    RealtimeSubtitleTranslator(File modelFile) {
        if (modelFile == null || !modelFile.isFile()) {
            throw new IllegalStateException("本地翻译模型不存在");
        }

        if (!VoxNexusNative.isAvailable()) {
            throw new IllegalStateException("VoxNexus 原生库不可用");
        }

        String error = VoxNexusNative.load(modelFile.getAbsolutePath());

        if (error != null && !error.trim().isEmpty()) {
            throw new IllegalStateException(
                    "本地翻译模型加载失败：" + error);
        }

        worker.execute(this::translateLoop);
    }

    void translate(
            String sourceLanguage,
            String source,
            Listener listener) {

        String text = Objects.toString(source, "").trim();

        if (text.isEmpty() || listener == null || released) return;

        String language = normalizeLanguage(sourceLanguage);

        // 中文和中英混合识别结果不直接送入英文翻译流程。
        if (isMandarin(language)) {
            listener.onResult(text);
            return;
        }

        if (!isSupportedSource(language)) {
            listener.onResult(text);
            return;
        }

        TranslationTask task = new TranslationTask(
                language,
                text,
                listener,
                generation.get());

        synchronized (queueLock) {
            if (released) return;

            if (queue.size() >= QUEUE_CAPACITY) {
                queue.removeFirst();
            }

            queue.addLast(task);
            queueLock.notifyAll();
        }
    }

    void reset() {
        generation.incrementAndGet();

        synchronized (queueLock) {
            queue.clear();
            queueLock.notifyAll();
        }

        if (!released) {
            VoxNexusNative.cancel();
        }
    }

    void release() {
        if (released) return;

        released = true;
        generation.incrementAndGet();

        synchronized (queueLock) {
            queue.clear();
            queueLock.notifyAll();
        }

        // 先请求原生推理取消，再等待工作线程真正退出。
        // 不能在线程仍执行 JNI 时提前释放原生上下文。
        VoxNexusNative.cancel();

        worker.shutdown();
        awaitWorker();

        VoxNexusNative.close();
    }

    private void translateLoop() {
        try {
            while (true) {
                TranslationTask task;

                synchronized (queueLock) {
                    while (!released && queue.isEmpty()) {
                        queueLock.wait();
                    }

                    if (released) return;

                    task = queue.removeFirst();
                }

                translateTask(task);
            }
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
        }
    }

    private void translateTask(TranslationTask task) {
        if (!isCurrent(task)) return;

        String result = task.source();

        try {
            String translated = VoxNexusNative.translate(
                    task.source(),
                    task.sourceLanguage(),
                    TARGET_LANGUAGE);

            if (translated != null && !translated.trim().isEmpty()) {
                result = translated.trim();
            }
        } catch (Throwable ignored) {
            // 本地翻译失败时保留 ASR 原文，不阻断字幕时间轴。
            result = task.source();
        }

        if (isCurrent(task)) {
            task.listener().onResult(result);
        }
    }

    private boolean isCurrent(TranslationTask task) {
        return !released && task.generation() == generation.get();
    }

    private void awaitWorker() {
        boolean interrupted = false;

        try {
            while (true) {
                try {
                    if (worker.awaitTermination(
                            Long.MAX_VALUE,
                            TimeUnit.NANOSECONDS)) {
                        return;
                    }
                } catch (InterruptedException error) {
                    interrupted = true;
                }
            }
        } finally {
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private static boolean isMandarin(String language) {
        return language.equals("zh")
                || language.equals("yue")
                || language.equals("zh-en")
                || language.equals("cmn")
                || language.equals("zh-hans");
    }

    private static boolean isSupportedSource(String language) {
        return language.equals("en")
                || language.equals("de")
                || language.equals("fr")
                || language.equals("es")
                || language.equals("ja");
    }

    private static String normalizeLanguage(String language) {
        return Objects.toString(language, "")
                .trim()
                .toLowerCase(Locale.ROOT);
    }

    private record TranslationTask(
            String sourceLanguage,
            String source,
            Listener listener,
            int generation) {
    }
}
