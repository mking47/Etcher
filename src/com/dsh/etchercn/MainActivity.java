package com.dsh.etchercn;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.BufferedInputStream;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.GZIPInputStream;

public class MainActivity extends Activity {

    private static final int REQ_IMG = 1001;
    private static final long CHUNK = 8L * 1024 * 1024;

    private static final int T_AUTO = 0, T_LIGHT = 1, T_DARK = 2;

    private TextView tvImage, tvDevice, tvStatus, tvLog;
    private ProgressBar bar;
    private Button bImg, bDev, bGo, bVerify, bFmt, bTheme, bHelp;
    private final Handler ui = new Handler(Looper.getMainLooper());

    private File cached;
    private long cachedSize;
    private Dev target;
    private volatile boolean busy;

    static class Dev {
        String node; long sectors; String model;
        String desc() {
            return "/dev/block/" + node + "   " + human(sectors * 512)
                 + (model == null || model.trim().length() == 0 ? "" : ("   " + model.trim()));
        }
        String partNode() {
            return "/dev/block/" + node + (node.startsWith("mmcblk") ? "p1" : "1");
        }
        static String human(long b) {
            if (b >= 1073741824L) return String.format("%.1f GB", b / 1073741824.0);
            return String.format("%.0f MB", b / 1048576.0);
        }
    }

    static class Res { int code; String out; }

    static final String[] SU_CANDIDATES = {
            "su", "/data/adb/ap/bin/su", "/data/adb/ksu/bin/su",
            "/data/adb/magisk/su", "/system/xbin/su", "/system/bin/su"
    };
    static String SU_PATH = null;

    static Res execSu(String bin, String cmd) {
        Res r = new Res();
        try {
            Process p = Runtime.getRuntime().exec(new String[]{bin, "-c", cmd + " 2>&1"});
            BufferedReader br = new BufferedReader(new InputStreamReader(p.getInputStream(), "UTF-8"));
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = br.readLine()) != null) sb.append(line).append('\n');
            r.code = p.waitFor();
            r.out = sb.toString();
        } catch (Exception ex) {
            r.code = -1;
            r.out = "异常: " + ex.getMessage();
        }
        return r;
    }

    static Res sh(String cmd) {
        if (SU_PATH != null) return execSu(SU_PATH, cmd);
        Res last = null;
        for (String c : SU_CANDIDATES) {
            Res r = execSu(c, cmd);
            if (r.code == 0 && !r.out.contains("inaccessible")
                    && !r.out.contains("No such file") && !r.out.contains("异常")) {
                SU_PATH = c;
                return r;
            }
            last = r;
        }
        return last == null ? new Res() : last;
    }

    static String probeRoot() {
        StringBuilder sb = new StringBuilder();
        for (String c : SU_CANDIDATES) {
            Res r = execSu(c, "id");
            String o = r.out == null ? "" : r.out.trim().replace('\n', ' ');
            if (o.length() > 60) o = o.substring(0, 60);
            sb.append(c).append(" => code=").append(r.code)
              .append(" ").append(o).append('\n');
            if (r.code == 0 && r.out.contains("uid=0")) { SU_PATH = c; }
        }
        return sb.toString();
    }

    // ---------- 主题 ----------
    private SharedPreferences prefs() {
        return getSharedPreferences("cfg", MODE_PRIVATE);
    }

    private int themeMode() {
        return prefs().getInt("theme", T_AUTO);
    }

    private boolean systemDark() {
        return (getResources().getConfiguration().uiMode
                & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
    }

    private boolean isDarkNow() {
        int m = themeMode();
        if (m == T_DARK) return true;
        if (m == T_LIGHT) return false;
        return systemDark();
    }

    private String themeLabel() {
        int m = themeMode();
        if (m == T_DARK) return "深色";
        if (m == T_LIGHT) return "浅色";
        return "跟随系统";
    }

    @Override
    protected void onCreate(Bundle b) {
        setTheme(isDarkNow() ? android.R.style.Theme_DeviceDefault
                             : android.R.style.Theme_DeviceDefault_Light);
        super.onCreate(b);
        buildUi();
        ui.postDelayed(new Runnable() { public void run() { checkRoot(true); } }, 600);
    }

    private void buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(18);
        root.setPadding(pad, dp(16), pad, dp(24));

        ScrollView sv = new ScrollView(this);
        sv.addView(root, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        setContentView(sv);

        TextView t = new TextView(this);
        t.setText("Etcher");
        t.setTextSize(22);
        t.setPadding(0, 0, 0, dp(4));
        root.addView(t);

        TextView sub = new TextView(this);
        sub.setText("把 .img / .img.gz 写入 U 盘或 SD 卡，也可格式化（需 root）");
        sub.setTextSize(13);
        sub.setPadding(0, 0, 0, dp(14));
        root.addView(sub);

        tvImage = kv(root, "① 镜像：", "未选择");
        bImg = btn(root, "选择镜像文件");
        tvDevice = kv(root, "② 目标：", "未选择");
        bDev = btn(root, "刷新并选择目标设备");

        bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(100);
        bar.setProgress(0);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(24));
        blp.topMargin = dp(10);
        root.addView(bar, blp);

        tvStatus = new TextView(this);
        tvStatus.setText("就绲");
        tvStatus.setTextSize(14);
        tvStatus.setPadding(0, dp(6), 0, dp(12));
        root.addView(tvStatus);

        bGo = btn(root, "③ 开始写入（会清空目标）");
        bVerify = btn(root, "校验写入结果");
        bFmt = btn(root, "格式化目标设备（FAT32 / exFAT / ext4）");
        bTheme = btn(root, "主题：" + themeLabel());
        bHelp = btn(root, "使用说明（中文）");

        TextView lt = new TextView(this);
        lt.setText("运行日志");
        lt.setTextSize(14);
        lt.setPadding(0, dp(16), 0, dp(4));
        root.addView(lt);

        tvLog = new TextView(this);
        tvLog.setTextSize(11);
        tvLog.setText("");

        ScrollView logSc = new ScrollView(this);
        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(150));
        logSc.addView(tvLog);
        root.addView(logSc, llp);

        bImg.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { pickImage(); }
        });
        bDev.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { listDevices(); }
        });
        bGo.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { confirmWrite(); }
        });
        bVerify.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { doVerify(); }
        });
        bFmt.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { pickFs(); }
        });
        bTheme.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { cycleTheme(); }
        });
        bHelp.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                startActivity(new Intent(MainActivity.this, HelpActivity.class));
            }
        });
    }

    private void cycleTheme() {
        int m = themeMode();
        int next = (m == T_AUTO) ? T_LIGHT : (m == T_LIGHT ? T_DARK : T_AUTO);
        prefs().edit().putInt("theme", next).commit();
        recreate();
    }

    @Override
    public void onConfigurationChanged(Configuration nc) {
        super.onConfigurationChanged(nc);
        if (themeMode() == T_AUTO) recreate();
    }

    private boolean checkRoot(boolean verbose) {
        if (SU_PATH == null) {
            String diag = probeRoot();
            if (verbose) log("root 探测:\n" + diag);
        }
        Res r = sh("id");
        boolean ok = r.code == 0 && r.out.contains("uid=0");
        log(ok ? "✔ root 可用，可以写入/格式化"
               : "✖ 未获得 root，点写入时请在授权弹框选「允许」");
        if (!ok && verbose) {
            String e = r.out == null ? "" : r.out.trim();
            if (e.length() > 200) e = e.substring(0, 200);
            log("错误详情: " + e);
        }
        return ok;
    }

    private void rootDialog() {
        String msg = "本应用需要 root 才能写入磁盘镜像或格式化 U 盘。\n\n"
            + "本机的 root 方案对未授权应用隐藏了 su，需要先授权：\n\n"
            + "【APatch】打开 APatch → 底部「超级用户」→ 右上角 + → 勾选本应用 → 保存\n\n"
            + "【KernelSU】KernelSU → 超级用户 → 选择本应用并允许\n\n"
            + "【Magisk】打开 Magisk → 超级用户 → 允许本应用\n\n"
            + "授权后回到本页点「重试检测」。\n\n"
            + "注：授权按 UID 记录，重装应用后 UID 会变，需要重新授权。";
        new AlertDialog.Builder(this)
            .setTitle("需要 root 授权")
            .setMessage(msg)
            .setPositiveButton("重试检测", new DialogInterface.OnClickListener() {
                public void onClick(DialogInterface d, int w) { checkRoot(true); }
            })
            .setNeutralButton("查看说明", new DialogInterface.OnClickListener() {
                public void onClick(DialogInterface d, int w) {
                    startActivity(new Intent(MainActivity.this, HelpActivity.class));
                }
            })
            .setNegativeButton("取消", null)
            .show();
    }

    private void pickImage() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        try {
            startActivityForResult(i, REQ_IMG);
        } catch (Exception e) {
            toast("无法打开文件选择器");
        }
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == REQ_IMG && res == RESULT_OK && data != null && data.getData() != null) {
            stageImage(data.getData());
        }
    }

    private void stageImage(final Uri uri) {
        if (busy) { toast("正在忙，请稍后"); return; }
        busy = true;
        tvStatus.setText("正在读取镜像…");
        bar.setProgress(0);
        new Thread(new Runnable() {
            public void run() {
                try {
                    File f = new File(getFilesDir(), "src.img");
                    InputStream raw = getContentResolver().openInputStream(uri);
                    BufferedInputStream bin = new BufferedInputStream(raw, 65536);
                    bin.mark(2);
                    int m1 = bin.read(), m2 = bin.read();
                    bin.reset();
                    InputStream in = (m1 == 0x1f && m2 == 0x8b)
                            ? new GZIPInputStream(bin, 65536) : bin;
                    FileOutputStream out = new FileOutputStream(f);
                    byte[] buf = new byte[65536];
                    long total = 0, lastTick = 0;
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        out.write(buf, 0, n);
                        total += n;
                        if (total - lastTick > 4194304L) {
                            lastTick = total;
                            final long tt = total;
                            ui.post(new Runnable() { public void run() {
                                tvStatus.setText("正在读取镜像：" + Dev.human(tt));
                            }});
                        }
                    }
                    out.getFD().sync();
                    out.close();
                    in.close();
                    cached = f;
                    cachedSize = total;
                    ui.post(new Runnable() { public void run() {
                        tvImage.setText(Dev.human(cachedSize));
                        tvStatus.setText("镜像就绪，可以选目标设备");
                        log("✔ 镜像已就绪：" + Dev.human(cachedSize)
                            + (m1 == 0x1f ? "（已解压 gzip）" : ""));
                        busy = false;
                    }});
                } catch (Exception e) {
                    ui.post(new Runnable() { public void run() {
                        tvStatus.setText("读取失败");
                        log("✖ " + e);
                        busy = false;
                    }});
                }
            }
        }).start();
    }

    private void listDevices() {
        if (busy) { toast("正在忙，请稍后"); return; }
        busy = true;
        tvStatus.setText("正在查找 U 盘/SD 卡…");
        new Thread(new Runnable() {
            public void run() {
                String cmd = "for d in /sys/block/sd* /sys/block/mmcblk*; do [ -e \"$d\" ] || continue; "
                        + "n=${d##*/}; p=$(readlink -f $d); ok=0; "
                        + "case \"$p\" in *usb*|*mmc*) ok=1;; esac; [ $ok = 1 ] || continue; "
                        + "s=$(cat $d/size 2>/dev/null); m=$(cat $d/device/model 2>/dev/null); "
                        + "echo \"$n|$s|$m\"; done";
                Res r = sh(cmd);
                final List<Dev> list = new ArrayList<Dev>();
                if (r.code == 0) {
                    for (String ln : r.out.split("\n")) {
                        String[] p = ln.trim().split("\\|", -1);
                        if (p.length < 2 || p[0].length() == 0) continue;
                        try {
                            Dev d = new Dev();
                            d.node = p[0];
                            d.sectors = Long.parseLong(p[1].trim());
                            d.model = p.length > 2 ? p[2] : "";
                            list.add(d);
                        } catch (Exception ignored) {}
                    }
                }
                ui.post(new Runnable() { public void run() {
                    busy = false;
                    if (list.isEmpty()) {
                        tvStatus.setText("没有找到可写设备");
                        log("✖ 未发现 U 盘/SD 卡，请确认已插入");
                        return;
                    }
                    final String[] items = new String[list.size()];
                    for (int i = 0; i < list.size(); i++) items[i] = list.get(i).desc();
                    new AlertDialog.Builder(MainActivity.this)
                        .setTitle("选择目标设备")
                        .setItems(items, new DialogInterface.OnClickListener() {
                            public void onClick(DialogInterface dg, int which) {
                                target = list.get(which);
                                tvDevice.setText(target.desc());
                                tvStatus.setText("目标已选择");
                                log("✔ 目标：" + target.desc());
                            }
                        })
                        .setNegativeButton("取消", null)
                        .show();
                }});
            }
        }).start();
    }

    private void confirmWrite() {
        if (busy) { toast("正在忙，请稍后"); return; }
        if (cached == null || cachedSize <= 0) { toast("请先选择镜像"); return; }
        if (target == null) { toast("请先选择目标设备"); return; }
        if (!checkRoot(false)) { rootDialog(); return; }
        String msg = "即将把镜像写入：\n\n"
                + target.desc() + "\n\n"
                + "镜像大小：" + Dev.human(cachedSize) + "\n\n"
                + "⚠ 该存储设备上的全部数据会被覆盖，无法恢复。\n\n"
                + "若系统已挂载该卡，请先在系统里安全弹出。";
        new AlertDialog.Builder(this)
            .setTitle("确认写入")
            .setMessage(msg)
            .setPositiveButton("确认，开始写入", new DialogInterface.OnClickListener() {
                public void onClick(DialogInterface d, int w) { doWrite(); }
            })
            .setNegativeButton("取消", null)
            .show();
    }

    private void doWrite() {
        busy = true;
        final long total = cachedSize;
        final Dev d = target;
        bar.setProgress(0);
        tvStatus.setText("写入中…");
        log("=== 开始写入 " + d.node + " ===");
        new Thread(new Runnable() {
            public void run() {
                String img = cached.getAbsolutePath();
                long off = 0;
                long t0 = System.currentTimeMillis();
                while (off < total) {
                    long len = Math.min(CHUNK, total - off);
                    long skipM = off / 1048576L;
                    long cntM = (len + 1048575L) / 1048576L;
                    Res r = sh("dd if='" + img + "' of=/dev/block/" + d.node
                            + " bs=1M skip=" + skipM + " seek=" + skipM
                            + " count=" + cntM + " conv=notrunc");
                    if (r.code != 0) {
                        final String err = r.out;
                        ui.post(new Runnable() { public void run() {
                            tvStatus.setText("写入失败");
                            log("✖ 写入失败：" + err);
                            busy = false;
                        }});
                        return;
                    }
                    off += len;
                    final int pct = (int) (off * 100 / total);
                    final long done = off;
                    ui.post(new Runnable() { public void run() {
                        bar.setProgress(pct);
                        tvStatus.setText("写入中… " + pct + "%  ("
                                + Dev.human(done) + " / " + Dev.human(total) + ")");
                    }});
                }
                sh("sync");
                final long secs = (System.currentTimeMillis() - t0) / 1000;
                ui.post(new Runnable() { public void run() {
                    bar.setProgress(100);
                    tvStatus.setText("写入完成，请拔插设备");
                    log("✔ 写入完成，耗时 " + secs + " 秒");
                    log("建议点「校验写入结果」确认");
                    busy = false;
                }});
            }
        }).start();
    }

    private void doVerify() {
        if (busy) { toast("正在忙，请稍后"); return; }
        if (cached == null || target == null) { toast("请先选镜像和目标"); return; }
        if (!checkRoot(false)) { rootDialog(); return; }
        busy = true;
        tvStatus.setText("校验中…");
        new Thread(new Runnable() {
            public void run() {
                Res a = sh("md5sum '" + cached.getAbsolutePath() + "'");
                Res b = sh("head -c " + cachedSize + " /dev/block/" + target.node + " | md5sum");
                String ha = first32(a.out), hb = first32(b.out);
                final boolean ok = ha.length() == 32 && ha.equals(hb);
                ui.post(new Runnable() { public void run() {
                    if (ok) {
                        tvStatus.setText("校验通过");
                        log("✔ 校验通过：" + ha);
                    } else {
                        tvStatus.setText("校验不一致");
                        log("✖ 源：" + a.out + "  目标：" + b.out);
                    }
                    busy = false;
                }});
            }
        }).start();
    }

    // ---------- 格式化 ----------
    private void pickFs() {
        if (busy) { toast("正在忙，请稍后"); return; }
        if (target == null) { toast("请先选择目标设备"); return; }
        if (!checkRoot(false)) { rootDialog(); return; }
        final String[] labels = {
            "FAT32（兼容性最好，单文件≤ 4GB）",
            "exFAT（支持大文件，Windows/macOS 通用）",
            "ext4（Linux / OpenWrt 设备用）"
        };
        final String[] keys = {"fat32", "exfat", "ext4"};
        new AlertDialog.Builder(this)
            .setTitle("选择文件系统")
            .setItems(labels, new DialogInterface.OnClickListener() {
                public void onClick(DialogInterface dg, int which) {
                    confirmFormat(keys[which], labels[which]);
                }
            })
            .setNegativeButton("取消", null)
            .show();
    }

    private void confirmFormat(final String fs, String label) {
        String msg = "即将格式化：\n\n" + target.desc()
                + "\n\n文件系统：" + label
                + "\n\n⚠ 会重建分区表并清空该设备上全部数据，无法恢复。";
        new AlertDialog.Builder(this)
            .setTitle("确认格式化")
            .setMessage(msg)
            .setPositiveButton("确认格式化", new DialogInterface.OnClickListener() {
                public void onClick(DialogInterface d, int w) { doFormat(fs); }
            })
            .setNegativeButton("取消", null)
            .show();
    }

    private void doFormat(final String fs) {
        busy = true;
        final Dev d = target;
        bar.setProgress(0);
        tvStatus.setText("格式化中…");
        log("=== 开始格式化 " + d.node + " (" + fs + ") ===");
        new Thread(new Runnable() {
            public void run() {
                final StringBuilder logBuf = new StringBuilder();

                // 1) 卸载该盘所有分区
                sh("for m in $(awk '{print $1}' /proc/mounts | grep '/dev/block/" + d.node + "'); "
                 + "do umount $m 2>/dev/null; done");
                ui.post(new Runnable() { public void run() { bar.setProgress(15); } });

                // 2) 重建单分区表
                Res z = sh("sgdisk --zap-all /dev/block/" + d.node);
                logBuf.append("清分区表: code=").append(z.code)
                      .append(" ").append(z.out.trim()).append('\n');
                Res c = sh("sgdisk --new=1:0:0 /dev/block/" + d.node);
                logBuf.append("建分区: code=").append(c.code)
                      .append(" ").append(c.out.trim()).append('\n');
                if (z.code != 0 || c.code != 0) {
                    ui.post(new Runnable() { public void run() {
                        tvStatus.setText("分区失败");
                        log("✖ 分区失败\n" + logBuf);
                        busy = false;
                    }});
                    return;
                }
                ui.post(new Runnable() { public void run() { bar.setProgress(40); } });

                try { Thread.sleep(1500); } catch (InterruptedException ignored) {}

                // 3) 建文件系统
                String dev = d.partNode();
                String cmd;
                if (fs.equals("fat32")) {
                    cmd = "newfs_msdos -F 32 -L ETCHER " + dev;
                } else if (fs.equals("exfat")) {
                    cmd = "mkfs.exfat -L ETCHER " + dev;
                } else {
                    cmd = "mkfs.ext4 -F -L ETCHER " + dev;
                }
                final Res m = sh(cmd);
                logBuf.append("mkfs: ").append(cmd).append('\n')
                      .append("code=").append(m.code)
                      .append(" ").append(m.out.trim()).append('\n');
                sh("sync");
                ui.post(new Runnable() { public void run() {
                    bar.setProgress(100);
                    if (m.code == 0) {
                        tvStatus.setText("格式化完成");
                        log("✔ 格式化完成：" + fs + "  " + dev);
                    } else {
                        tvStatus.setText("格式化失败");
                        log("✖ 格式化失败\n" + logBuf);
                    }
                    log("提示：重新插拔设备后系统会挂载新分区");
                    busy = false;
                }});
            }
        }).start();
    }

    static String first32(String s) {
        if (s == null) return "";
        String t = s.trim();
        int sp = t.indexOf(' ');
        if (sp > 0) t = t.substring(0, sp);
        return t.length() >= 32 ? t.substring(0, 32) : t;
    }

    private TextView kv(LinearLayout root, String k, String v) {
        TextView tv = new TextView(this);
        tv.setText(k + v);
        tv.setTextSize(14);
        tv.setPadding(0, dp(8), 0, dp(2));
        root.addView(tv);
        return tv;
    }

    private Button btn(LinearLayout root, String text) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(6);
        root.addView(b, lp);
        return b;
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }

    private void log(final String s) {
        runOnUiThread(new Runnable() { public void run() {
            tvLog.append(s + "\n");
        }});
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }
}
