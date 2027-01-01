package com.antigem.streamx;

import android.app.Application;
import android.util.Log;
import java.io.PrintWriter;
import java.io.StringWriter;

public class StreamXApp extends Application {
    private static volatile boolean handlerInstalled = false;

    @Override
    public void onCreate() {
        super.onCreate();
        Lang.init(this);
        installCrashHandlerOnce();
    }

    private void installCrashHandlerOnce() {
        if (handlerInstalled) {
            return;
        }
        synchronized (StreamXApp.class) {
            if (handlerInstalled) {
                return;
            }
            final Thread.UncaughtExceptionHandler previous = Thread.getDefaultUncaughtExceptionHandler();
            Thread.setDefaultUncaughtExceptionHandler(new Thread.UncaughtExceptionHandler() {
                @Override
                public void uncaughtException(Thread thread, Throwable throwable) {
                    try {
                        StringWriter sw = new StringWriter();
                        throwable.printStackTrace(new PrintWriter(sw));
                        String trace = sw.toString();
                        if (trace.length() > 16000) {
                            trace = trace.substring(0, 16000);
                        }
                        getSharedPreferences("streamx_crash", MODE_PRIVATE)
                                .edit()
                                .putString("last", trace)
                                .commit();
                        Log.e("TS_CRASH", trace);
                    } catch (Throwable ignored) {
                    }
                    if (previous != null) {
                        previous.uncaughtException(thread, throwable);
                    }
                }
            });
            handlerInstalled = true;
        }
    }
}
