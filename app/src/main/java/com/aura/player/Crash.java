package com.aura.player;

import android.content.Context;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.FileWriter;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.lang.Thread;

/** Uncaught-exception logger: writes a stack trace to a file so the next launch can show it. */
public class Crash {
    static boolean on;

    /** Installs a default uncaught-exception handler that saves the trace via write(). */
    public static void install(final Context context) {
        if (!on) {
            on = true;
            final Thread.UncaughtExceptionHandler defaultUncaughtExceptionHandler = Thread.getDefaultUncaughtExceptionHandler();
            Thread.setDefaultUncaughtExceptionHandler(new Thread.UncaughtExceptionHandler() {
                @Override
                public void uncaughtException(Thread thread, Throwable th) {
                    try {
                        Crash.write(context, "Thread: " + thread.getName() + "\n" + Crash.trace(th));
                    } catch (Throwable th2) {
                    }
                    if (defaultUncaughtExceptionHandler != null) {
                        defaultUncaughtExceptionHandler.uncaughtException(thread, th);
                    }
                }
            });
        }
    }

    /** Returns the full stack trace of a Throwable as text. */
    public static String trace(Throwable th) {
        StringWriter stringWriter = new StringWriter();
        th.printStackTrace(new PrintWriter(stringWriter));
        return stringWriter.toString();
    }

    /** Writes crash text to the crash-log file in internal storage. */
    public static void write(Context context, String str) throws IOException {
        FileWriter fileWriter = new FileWriter(new File(context.getFilesDir(), "crash.txt"));
        fileWriter.write(str);
        fileWriter.close();
    }

    /** Reads (and clears) the saved crash log, or null if none. */
    public static String last(Context context) {
        try {
            File file = new File(context.getFilesDir(), "crash.txt");
            if (!file.exists()) {
                return null;
            }
            BufferedReader bufferedReader = new BufferedReader(new FileReader(file));
            StringBuilder sb = new StringBuilder();
            while (true) {
                String readLine = bufferedReader.readLine();
                if (readLine == null) {
                    bufferedReader.close();
                    file.delete();
                    return sb.toString();
                }
                sb.append(readLine).append('\n');
            }
        } catch (Throwable th) {
            return null;
        }
    }
}
