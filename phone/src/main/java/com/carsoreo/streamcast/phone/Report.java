package com.carsoreo.streamcast.phone;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.os.Build;
import android.webkit.WebView;

import com.carsoreo.streamcast.link.Urls;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayDeque;
import java.util.Locale;

/**
 * What the app did last, for somebody who wants to know why a page did not work. It stays on the phone until its owner shares it. No
 * cookies, nothing behind a "?", and no part of an address that looks like a key.
 */
final class Report {

    private static final int MOST_LINES = 400;
    private static final ArrayDeque<String> lines = new ArrayDeque<>();
    private static File file;

    private Report() {
    }

    /** Once for the app: goes on with what was written before, and writes down a crash. */
    static synchronized void start(Context context) {
        if (file != null) return;
        file = new File(context.getFilesDir(), "report.txt");
        ArrayDeque<String> since = new ArrayDeque<>(lines);
        lines.clear();
        try {
            if (file.exists()) lines.addAll(Files.readAllLines(file.toPath(), StandardCharsets.UTF_8));
        } catch (IOException e) {
            // Then it starts here.
        }
        lines.addAll(since);
        PackageInfo web = WebView.getCurrentWebViewPackage();
        say("--- Stream Cast " + version(context) + ", Android " + Build.VERSION.RELEASE + ", WebView " + (web == null ? "?" : web.versionName));
        Thread.UncaughtExceptionHandler before = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((thread, error) -> {
            // Not its message, which may hold an address.
            StringBuilder said = new StringBuilder("crash " + error.getClass().getName());
            for (Throwable cause = error; cause != null; cause = cause.getCause()) {
                StackTraceElement[] trace = cause.getStackTrace();
                for (int i = 0; i < Math.min(8, trace.length); i++) said.append("\n    ").append(trace[i]);
                if (cause.getCause() != null) said.append("\n  from ").append(cause.getCause().getClass().getName());
            }
            say(said.toString());
            keep();
            if (before != null) before.uncaughtException(thread, error);
        });
    }

    private static String version(Context context) {
        try {
            return context.getPackageManager().getPackageInfo(context.getPackageName(), 0).versionName;
        } catch (android.content.pm.PackageManager.NameNotFoundException e) {
            return "?";
        }
    }

    static synchronized void say(String what) {
        lines.add(String.format(Locale.ROOT, "%1$tm-%1$td %1$tT  %2$s", System.currentTimeMillis(), what));
        while (lines.size() > MOST_LINES) lines.remove();
    }

    static synchronized String text() {
        return String.join("\n", lines);
    }

    static synchronized void clear() {
        lines.clear();
        keep();
    }

    static synchronized void keep() {
        if (file == null) return;
        try {
            Files.write(file.toPath(), text().getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            // No room: nothing that matters is lost.
        }
    }

    /** Of a stream only where it is and what it is called: some have a name and a password on the way. */
    static String stream(String url) {
        if (!Urls.isWeb(url)) return "?";
        String name = Urls.path(url).substring(Urls.path(url).lastIndexOf('/') + 1);
        return Urls.host(url) + "/…/" + (isKey(name) ? hidden(name) : name);
    }

    private static boolean isKey(String part) {
        return part.length() > 60 || part.matches(".*[A-Za-z0-9_=~%]{20,}.*")
                || part.matches(".*[A-Za-z0-9_=~%-]{16,}.*") && part.matches(".*\\d.*") && !part.matches("[a-z]+(-[a-z0-9]{1,12})+(\\.[a-z0-9]+)?");
    }

    private static String hidden(String part) {
        int dot = part.lastIndexOf('.');
        return "…" + (dot > 0 && part.length() - dot < 6 ? part.substring(dot) : "");
    }

    /** The address of a page without what may be somebody's key to it. */
    static String place(String url) {
        if (!Urls.isWeb(url)) return "?";
        StringBuilder said = new StringBuilder(Urls.host(url));
        for (String part : Urls.path(url).split("/")) {
            if (part.isEmpty()) continue;
            said.append('/').append(isKey(part) ? hidden(part) : part);
        }
        return said.toString();
    }
}
