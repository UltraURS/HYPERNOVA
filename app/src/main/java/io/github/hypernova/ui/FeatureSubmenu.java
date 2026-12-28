// SPDX-License-Identifier: GPL-3.0-only
package io.github.hypernova.ui;

import io.github.hypernova.config.Feature;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** Groups multi-feature UI flows into shared submenu pages across target packages. */
enum FeatureSubmenu {
    NOTIFICATIONS_AND_CONTROL_CENTER(
        "notifications_control_center",
        "通知与控制中心",
        "今日移动流量、通知锁定与置顶、一键清理、控制中心截屏菜单",
        null,
        Feature.TRAFFIC,
        Feature.NOTIFICATION_CONTROLS,
        Feature.NOTIFICATION_CLEAR_ALL,
        Feature.SCREENSHOT_MENU
    ),
    SIDEBAR_AND_FREEFORM(
        "sidebar_freeform",
        "侧边栏与小窗",
        "返回手势呼出与阈值、隐藏触发条、外滑收回、侧边栏拓展、底角斜划、小窗关闭按钮",
        null,
        Feature.SIDEBAR_GESTURE,
        Feature.SIDEBAR_HIDE_TRIGGER,
        Feature.SIDEBAR_SWIPE_CLOSE,
        Feature.SIDEBAR_EXPAND,
        Feature.FREEFORM_CLOSE
    ),
    CORNER_WHEEL_GROUP(
        "corner_wheel_group",
        "底角斜划",
        "管理收藏应用、竖/横屏底角斜划开关与轮盘转速（0.1x～2.0x）",
        "sidebar_freeform",
        Feature.CORNER_WHEEL,
        Feature.CORNER_WHEEL_LANDSCAPE
    ),
    BLUETOOTH_RECONNECT(
        "bluetooth_reconnect_group",
        "蓝牙自动重连",
        "已配对设备自动连接设置、尝试次数与重连状态提示",
        null,
        Feature.BLUETOOTH_RECONNECT,
        Feature.BLUETOOTH_PROMPTS
    ),
    AUTO_POWER_SAVE(
        "auto_power_save_group",
        "自动省电",
        "自动省电设置开关与触发电量阈值（20%～80%）",
        null,
        Feature.AUTO_POWER_SAVE
    ),
    MARKET_NAVIGATION(
        "market_navigation",
        "自定义底部导航栏",
        "开启相应开关隐藏导航项，至少保留一项",
        null,
        Feature.MARKET_HIDE_HOME,
        Feature.MARKET_HIDE_GAMES,
        Feature.MARKET_HIDE_RANK,
        Feature.MARKET_HIDE_QUICK,
        Feature.MARKET_HIDE_MINE
    ),
    CHARGE_CONTROL(
        "charge_control_group",
        "控制充电",
        "开启充电控制开关与断开阈值（50%～100%）",
        null,
        Feature.CHARGE_CONTROL
    );

    static final String[][] PACKAGES = {
        {"设置", "com.android.settings"},
        {"系统界面", "com.android.systemui"},
        {"系统更新", "com.android.updater"},
        {"系统桌面", "com.miui.home"},
        {"主题壁纸", "com.android.thememanager"},
        {"手机管家", "com.miui.securitycenter"},
        {"系统安全组件", "com.miui.guardprovider"},
        {"应用商店", "com.xiaomi.market"},
        {"应用包管理组件", "com.miui.packageinstaller"},
        {"日历", "com.android.calendar"},
        {"天气", "com.miui.weather2"},
        {"超级小爱", "com.miui.voiceassist"},
        {"截屏", "com.miui.screenshot"},
        {"小米运动健康", "com.mi.health"},
        {"USIM 卡应用", "com.android.stk"},
        {"SystemHelper", "com.mobiletools.systemhelper"},
        {"RegService", "com.miui.dmregservice"},
        {"Analytics", "com.miui.analytics"}
    };

    final String id, title, summary, parentId;
    final List<Feature> features;
    final Set<String> packages;

    FeatureSubmenu(String id, String title, String summary, String parentId, Feature... items) {
        this.id = id;
        this.title = title;
        this.summary = summary;
        this.parentId = parentId;
        this.features = List.of(items);
        Set<String> union = new LinkedHashSet<>();
        for (Feature item : items) union.addAll(item.packages);
        this.packages = Collections.unmodifiableSet(union);
    }

    FeatureSubmenu parent() {
        return byId(parentId);
    }

    FeatureSubmenu root() {
        FeatureSubmenu cursor = this;
        while (cursor.parentId != null) {
            FeatureSubmenu parent = cursor.parent();
            if (parent == null) break;
            cursor = parent;
        }
        return cursor;
    }

    List<FeatureSubmenu> children() {
        List<FeatureSubmenu> out = new ArrayList<>();
        for (FeatureSubmenu submenu : values()) {
            if (id.equals(submenu.parentId)) out.add(submenu);
        }
        return out;
    }

    boolean containsFeatureKey(String featureKey) {
        if (featureKey == null) return false;
        for (Feature feature : features) if (feature.key.equals(featureKey)) return true;
        for (FeatureSubmenu child : children()) if (child.containsFeatureKey(featureKey)) return true;
        return false;
    }

    boolean spansMultipleScopes() {
        FeatureSubmenu rootMenu = root();
        if (rootMenu.packages.size() > 1) return true;
        for (FeatureSubmenu child : rootMenu.children()) {
            for (String pkg : child.packages) {
                if (!rootMenu.packages.contains(pkg)) return true;
            }
        }
        return false;
    }

    String scopeNote(Feature feature) {
        if (!spansMultipleScopes() || !features.contains(feature)) return null;
        List<String> names = packageNames(feature.packages);
        return names.isEmpty() ? null : "需勾选" + String.join("、", names) + "作用域";
    }

    String breadcrumbTitle() {
        FeatureSubmenu p = parent();
        return p != null ? p.title + " · " + title : title;
    }

    static List<String> packageNames(Collection<String> targets) {
        List<String> names = new ArrayList<>();
        for (String[] target : PACKAGES) {
            if (targets.contains(target[1])) names.add(target[0]);
        }
        return names;
    }

    static String[] category(String key) {
        for (String[] item : PACKAGES) if (item[1].equals(key)) return item;
        return null;
    }

    static FeatureSubmenu of(Feature feature) {
        for (FeatureSubmenu submenu : values()) {
            if (submenu.features.contains(feature)) return submenu;
        }
        return null;
    }

    static FeatureSubmenu topLevelOf(Feature feature) {
        FeatureSubmenu owner = of(feature);
        return owner != null ? owner.root() : null;
    }

    static FeatureSubmenu byId(String id) {
        if (id == null) return null;
        for (FeatureSubmenu submenu : values()) {
            if (submenu.id.equals(id)) return submenu;
        }
        return null;
    }
}
