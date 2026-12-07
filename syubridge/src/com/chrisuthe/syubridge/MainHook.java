package com.chrisuthe.syubridge;

import android.util.Log;
import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.PrintWriter;
import java.lang.reflect.Method;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.ArrayDeque;
import java.util.Deque;

public class MainHook implements IXposedHookLoadPackage {
    private static final String TAG = "SyuBridge";
    private static final Deque<String> rxRing = new ArrayDeque<>(128);
    private static volatile boolean serverStarted = false;
    private static volatile Method sendMethod = null;

    @Override
    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lpparam) throws Throwable {
        if (!"com.syu.ms".equals(lpparam.packageName)) {
            return;
        }
        Log.i(TAG, "Loaded inside com.syu.ms!");

        try {
            Class<?> zkClass = XposedHelpers.findClass("z.k", lpparam.classLoader);
            sendMethod = zkClass.getDeclaredMethod("s", int[].class);
            sendMethod.setAccessible(true);
            Log.i(TAG, "Resolved z.k.s(int...)");
        } catch (Throwable t) {
            Log.e(TAG, "Failed to resolve z.k.s", t);
        }

        try {
            XposedHelpers.findAndHookMethod(
                "z.i",
                lpparam.classLoader,
                "b",
                byte[].class,
                new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        byte[] data = (byte[]) param.args[0];
                        if (data == null || data.length == 0) return;
                        StringBuilder sb = new StringBuilder();
                        sb.append(System.currentTimeMillis()).append(" MCU_RX[");
                        int lim = Math.min(data.length, 48);
                        for (int i = 0; i < lim; i++) {
                            if (i > 0) sb.append(' ');
                            sb.append(String.format("%02X", data[i] & 0xFF));
                        }
                        if (data.length > lim) sb.append(" ...(").append(data.length).append(")");
                        sb.append(']');
                        String line = sb.toString();
                        synchronized (rxRing) {
                            if (rxRing.size() >= 100) rxRing.removeFirst();
                            rxRing.addLast(line);
                        }
                    }
                }
            );
            Log.i(TAG, "Hooked z.i.b(byte[])");
        } catch (Throwable t) {
            Log.e(TAG, "Failed to hook z.i.b", t);
        }

        try {
            XposedHelpers.findAndHookMethod(
                "k0.ec",
                lpparam.classLoader,
                "U2",
                byte[].class,
                int.class,
                int.class,
                new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        byte[] data = (byte[]) param.args[0];
                        int start = (Integer) param.args[1];
                        int len = (Integer) param.args[2];
                        if (data == null || len <= 0) return;
                        StringBuilder sb = new StringBuilder();
                        sb.append(System.currentTimeMillis()).append(" CAN_RX[");
                        int end = Math.min(data.length, start + len);
                        for (int i = start; i < end; i++) {
                            if (i > start) sb.append(' ');
                            sb.append(String.format("%02X", data[i] & 0xFF));
                        }
                        sb.append(']');
                        String line = sb.toString();
                        synchronized (rxRing) {
                            if (rxRing.size() >= 100) rxRing.removeFirst();
                            rxRing.addLast(line);
                        }
                        Log.d(TAG, line);
                    }
                }
            );
            Log.i(TAG, "Hooked k0.ec.U2(byte[], int, int)");
        } catch (Throwable t) {
            Log.e(TAG, "Failed to hook k0.ec.U2", t);
        }

        startServer();
    }

    private static synchronized void startServer() {
        if (serverStarted) return;
        serverStarted = true;
        Thread t = new Thread(() -> {
            try (ServerSocket ss = new ServerSocket(7870, 8, InetAddress.getByName("127.0.0.1"))) {
                Log.i(TAG, "Bridge listening on 127.0.0.1:7870");
                while (true) {
                    try (Socket s = ss.accept();
                         BufferedReader in = new BufferedReader(new InputStreamReader(s.getInputStream()));
                         PrintWriter out = new PrintWriter(s.getOutputStream(), true)) {
                        String cmd = in.readLine();
                        if (cmd == null) continue;
                        cmd = cmd.trim();
                        if ("ping".equals(cmd)) {
                            out.println("PONG syubridge active sendMethod=" + (sendMethod != null));
                        } else if (cmd.startsWith("rx")) {
                            synchronized (rxRing) {
                                for (String line : rxRing) {
                                    out.println(line);
                                }
                            }
                            out.println("END");
                        } else if (cmd.startsWith("tx ")) {
                            if (sendMethod == null) {
                                out.println("ERR sendMethod is null");
                            } else {
                                String[] parts = cmd.substring(3).trim().split("\\s+");
                                int[] bytes = new int[parts.length];
                                for (int i = 0; i < parts.length; i++) {
                                    String p = parts[i];
                                    if (p.startsWith("0x") || p.startsWith("0X")) {
                                        bytes[i] = Integer.parseInt(p.substring(2), 16);
                                    } else {
                                        bytes[i] = Integer.parseInt(p);
                                    }
                                }
                                sendMethod.invoke(null, (Object) bytes);
                                Log.i(TAG, "TX sent: " + cmd);
                                out.println("OK sent " + bytes.length + " bytes");
                            }
                        } else {
                            out.println("ERR unknown cmd (use: ping | rx | tx <b0> <b1> ...)");
                        }
                    } catch (Throwable e) {
                        Log.e(TAG, "Client error", e);
                    }
                }
            } catch (Throwable e) {
                Log.e(TAG, "Server socket error", e);
                serverStarted = false;
            }
        }, "SyuBridgeServer");
        t.setDaemon(true);
        t.start();
    }
}
