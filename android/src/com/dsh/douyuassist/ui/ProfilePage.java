package com.dsh.douyuassist.ui;

import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.graphics.Typeface;
import android.provider.Settings;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CheckBox;
import android.widget.CompoundButton;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.dsh.douyuassist.AppCore;
import com.dsh.douyuassist.novel.Novel;
import com.dsh.douyuassist.svc.KeepAliveService;
import com.dsh.douyuassist.task.Task;
import com.dsh.douyuassist.task.TaskStore;

import java.io.File;

/** Tab 4: account, settings, data, logs, about. */
public class ProfilePage {
    private final Host host;
    private final Context ctx;
    private final AppCore core;
    private final Theme t;

    private View root;
    private LinearLayout body;
    private TextView logView;

    public ProfilePage(Host host) {
        this.host = host;
        this.ctx = host.ctx();
        this.core = host.core();
        this.t = Theme.of(ctx);
    }

    private int d(float v) { return Ui.dp(ctx, v); }

    public View root() {
        if (root != null) return root;
        ScrollView sc = new ScrollView(ctx);
        sc.setBackgroundColor(t.bg);
        sc.setFillViewport(true);
        body = Ui.col(ctx);
        body.setPadding(d(16), d(12), d(16), d(28));
        sc.addView(body);
        root = sc;
        refresh();
        return root;
    }

    public void onLog() {
        if (logView != null) logView.setText(core.logs().text());
    }

    public void refresh() {
        if (body == null) return;
        body.removeAllViews();

        // ---- account ----
        LinearLayout ac = Ui.card(ctx, t);
        ac.addView(Ui.section(ctx, t, "账号"));
        ac.addView(Ui.space(ctx, 6));
        ac.addView(Ui.text(ctx, core.isLoggedIn() ? "已登录（Cookie 已保存）" : "未登录", 15, t.text, false));
        ac.addView(Ui.space(ctx, 8));
        LinearLayout ar = Ui.row(ctx);
        TextView qr = Ui.smallButton(ctx, t, "扫码登录", true);
        qr.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { host.qrLogin(); }
        });
        ar.addView(qr, Ui.lpWeight(1f, ViewGroup.LayoutParams.WRAP_CONTENT));
        TextView out = Ui.smallButton(ctx, t, "退出登录", false);
        out.setTextColor(t.danger);
        out.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                new AlertDialog.Builder(ctx).setMessage("清除本机登录 Cookie？")
                        .setPositiveButton("退出", new DialogInterface.OnClickListener() {
                            public void onClick(DialogInterface d, int w) {
                                core.logout();
                                refresh();
                                host.refreshPages();
                            }
                        }).setNegativeButton("取消", null).show();
            }
        });
        ar.addView(out, Ui.lpWeight(1f, ViewGroup.LayoutParams.WRAP_CONTENT));
        Ui.margin(out, ctx, 8, 0, 0, 0);
        ac.addView(ar);
        body.addView(ac);
        body.addView(Ui.space(ctx, 12));

        // ---- settings ----
        LinearLayout sc = Ui.card(ctx, t);
        sc.addView(Ui.section(ctx, t, "设置"));
        sc.addView(Ui.space(ctx, 4));
        final CheckBox ka = new CheckBox(ctx);
        ka.setText("后台保活（任务运行时显示低优先级通知）");
        ka.setTextColor(t.text);
        ka.setTextSize(14);
        ka.setChecked(core.keepAlive());
        ka.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            public void onCheckedChanged(CompoundButton b, boolean on) {
                core.prefs().edit().putBoolean("keepAlive", on).apply();
                KeepAliveService.refresh(ctx);
                if (on) host.toast(core.session().isActive() ? "已开启保活" : "已开启；任务运行时生效");
            }
        });
        sc.addView(ka);
        final CheckBox ks = new CheckBox(ctx);
        ks.setText("任务运行时保持屏幕常亮");
        ks.setTextColor(t.text);
        ks.setTextSize(14);
        ks.setChecked(core.keepScreenOn());
        ks.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            public void onCheckedChanged(CompoundButton b, boolean on) {
                core.prefs().edit().putBoolean("keepScreenOn", on).apply();
                if (on) host.act().getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                else host.act().getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            }
        });
        sc.addView(ks);
        TextView batt = Ui.smallButton(ctx, t, "电池优化设置", false);
        batt.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                try {
                    ctx.startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                    host.toast("在列表里找到「斗鱼助手」→ 不限制");
                } catch (Throwable e) {
                    host.toast("打不开电池优化设置");
                }
            }
        });
        sc.addView(batt);
        body.addView(sc);
        body.addView(Ui.space(ctx, 12));

        // ---- data ----
        LinearLayout dc = Ui.card(ctx, t);
        dc.addView(Ui.section(ctx, t, "数据"));
        dc.addView(Ui.space(ctx, 6));
        final File backup = new File(ctx.getExternalFilesDir(null), "douyu-backup.json");
        LinearLayout dr = Ui.row(ctx);
        TextView exp = Ui.smallButton(ctx, t, "导出备份", true);
        exp.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                try {
                    TaskStore.writeText(backup, core.exportBackup());
                    host.toast("已导出：" + backup.getAbsolutePath()
                            + "（任务 " + core.tasks().all().size() + " 个，小说进度 " + core.novels().all().size() + " 本）");
                    core.logs().add("备份已导出: " + backup.getAbsolutePath());
                } catch (Throwable e) {
                    host.toast("导出失败: " + e.getMessage());
                }
            }
        });
        dr.addView(exp, Ui.lpWeight(1f, ViewGroup.LayoutParams.WRAP_CONTENT));
        TextView imp = Ui.smallButton(ctx, t, "导入备份", false);
        imp.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                if (!backup.exists()) {
                    host.toast("没有找到备份文件：" + backup.getAbsolutePath());
                    return;
                }
                try {
                    String msg = core.importBackup(TaskStore.readText(backup));
                    host.toast(msg);
                    core.logs().add("备份已导入: " + msg);
                    refresh();
                    host.refreshPages();
                } catch (Throwable e) {
                    host.toast("导入失败: " + e.getMessage());
                }
            }
        });
        dr.addView(imp, Ui.lpWeight(1f, ViewGroup.LayoutParams.WRAP_CONTENT));
        Ui.margin(imp, ctx, 8, 0, 0, 0);
        dc.addView(dr);
        dc.addView(Ui.space(ctx, 6));
        dc.addView(Ui.text(ctx, "备份文件位置（应用专属目录，无需存储权限）：\n" + backup.getAbsolutePath(),
                12, t.sub, false));
        dc.addView(Ui.space(ctx, 8));
        TextView clear = Ui.smallButton(ctx, t, "清空全部数据", false);
        clear.setTextColor(t.danger);
        clear.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                int nt = core.tasks().all().size();
                int nn = core.novels().all().size();
                new AlertDialog.Builder(ctx)
                        .setMessage("清空 " + nt + " 个任务和 " + nn + " 本小说（含进度与原文）？此操作不可恢复。")
                        .setPositiveButton("清空", new DialogInterface.OnClickListener() {
                            public void onClick(DialogInterface d, int w) {
                                core.clearAll();
                                host.toast("已清空");
                                refresh();
                                host.refreshPages();
                            }
                        }).setNegativeButton("取消", null).show();
            }
        });
        dc.addView(clear);
        body.addView(dc);
        body.addView(Ui.space(ctx, 12));

        // ---- logs ----
        LinearLayout lc = Ui.card(ctx, t);
        LinearLayout lr = Ui.row(ctx);
        lr.addView(Ui.section(ctx, t, "日志（最近 200 条）"));
        lr.addView(new View(ctx), Ui.lpWeight(1f, 1));
        TextView clr = Ui.smallButton(ctx, t, "清空", false);
        clr.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                core.logs().clear();
                onLog();
            }
        });
        lr.addView(clr);
        lc.addView(lr);
        lc.addView(Ui.space(ctx, 6));
        logView = Ui.text(ctx, core.logs().text(), 11, t.text, false);
        logView.setTypeface(Typeface.MONOSPACE);
        logView.setBackground(Ui.round(ctx, t.logBg, 10));
        logView.setPadding(d(10), d(10), d(10), d(10));
        logView.setTextIsSelectable(true);
        lc.addView(logView);
        body.addView(lc);
        body.addView(Ui.space(ctx, 12));

        // ---- about ----
        LinearLayout ab = Ui.card(ctx, t);
        ab.addView(Ui.section(ctx, t, "关于"));
        ab.addView(Ui.space(ctx, 6));
        ab.addView(Ui.text(ctx, "斗鱼助手 v2.0", 15, t.text, true));
        ab.addView(Ui.space(ctx, 4));
        ab.addView(Ui.text(ctx,
                "非官方辅助工具，与斗鱼官方无关。登录、发送等操作均在应用内 WebView 中完成，Cookie 仅保存在本机。"
                        + "所有任务数据与日志只存本机，不收集、不上传。"
                        + "请遵守平台规则并自担使用风险。",
                12, t.sub, false));
        body.addView(ab);
    }
}
