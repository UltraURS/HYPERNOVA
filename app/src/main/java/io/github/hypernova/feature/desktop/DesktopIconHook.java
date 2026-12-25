// SPDX-License-Identifier: GPL-3.0-only
package io.github.hypernova.feature.desktop;

import android.app.Activity;
import android.app.ActivityOptions;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.drawable.AdaptiveIconDrawable;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.InsetDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.Parcel;
import android.os.Process;
import android.os.ResultReceiver;
import android.os.UserHandle;
import android.os.UserManager;
import android.util.LruCache;
import android.util.Pair;
import android.view.View;
import android.widget.Toast;
import de.robv.android.xposed.XC_MethodHook;
import io.github.hypernova.hook.HookLog;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.json.JSONException;

import static de.robv.android.xposed.XposedHelpers.*;

public final class DesktopIconHook {
    static final String SESSION = "io.github.hypernova.icon.session";
    static final int LOAD = 1, SAVE = 2, NATIVE = 3, IMAGE = 4, STAGE = 5;
    private static final String HOME = "com.miui.home.";
    private final Context context;
    private final ClassLoader loader;
    private volatile SharedPreferences unlockedPrefs;
    private final Handler worker;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final LruCache<String, Bitmap> cache = new LruCache<>(20);
    private final Class<?> shortcut, util;

    public static void install(Context context, ClassLoader loader) {
        new DesktopIconHook(context, loader).hook();
    }

    private DesktopIconHook(Context context, ClassLoader loader) {
        this.context = context;
        this.loader = loader;
        shortcut = findClass(HOME + "launcher.ShortcutInfo", loader);
        util = findClass(HOME + "launcher.bigicon.BigIconUtil", loader);
        HandlerThread thread = new HandlerThread("HYPERNOVA-icons");
        thread.start();
        worker = new Handler(thread.getLooper());
    }

    // Home starts in Direct Boot. Opening credential storage in Application.attach aborts
    // hook installation. Recheck on later binds because Home survives the first unlock.
    private SharedPreferences preferences() {
        SharedPreferences prefs = unlockedPrefs;
        if (prefs != null) return prefs;
        if (!context.getSystemService(UserManager.class).isUserUnlocked()) return null;
        prefs = context.getSharedPreferences("hypernova_desktop_icons", Context.MODE_PRIVATE);
        unlockedPrefs = prefs;
        return prefs;
    }

    private SharedPreferences bootLayout() {
        return context.createDeviceProtectedStorageContext()
            .getSharedPreferences("hypernova_desktop_spans", Context.MODE_PRIVATE);
    }

    private void hook() {
        // LoaderTask checks this cache before binding. A missing large resource resets the span.
        findAndHookMethod(HOME + "icon.IconProvider", loader, "getBigIconDrawable",
            String.class, String.class, UserHandle.class, int.class, int.class, String.class, new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam p) throws Throwable {
                    if (p.args[0] == null || p.args[1] == null || p.args[2] == null) return;
                    ComponentName app = new ComponentName((String) p.args[0], (String) p.args[1]);
                    String key = key(app, (UserHandle) p.args[2]);
                    IconSize size = IconSize.of((int) p.args[3], (int) p.args[4]);
                    if (size == IconSize.SMALL) return;
                    SharedPreferences prefs = preferences();
                    if (prefs == null) prefs = bootLayout();
                    if (size.span.equals(prefs.getString(key + "#active", null))) {
                        p.setResult(largeIcon(app, (UserHandle) p.args[2], key, size));
                    }
                }
            });
        Class<?> icon = findClass(HOME + "launcher.ShortcutIcon", loader);
        findAndHookMethod(icon, "setTitle", CharSequence.class, new XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam p) {
                String key = viewKey((View) p.thisObject);
                SharedPreferences prefs = preferences();
                if (key == null || prefs == null) return;
                String alias = prefs.getString(key, "");
                if (!alias.isEmpty()) p.args[0] = alias;
            }
        });
        findAndHookMethod(icon, "setIconDrawable", Drawable.class, Bitmap.class, new XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam p) {
                View view = (View) p.thisObject;
                String key = viewKey(view);
                SharedPreferences prefs = preferences();
                if (key == null || prefs == null || !IconSize.SMALL.span.equals(prefs.getString(key + "#active", null))
                        || sizeOf(view.getTag()) != IconSize.SMALL) return;
                Bitmap image = read(IconSize.SMALL.key(key));
                if (image == null) return;
                // Compensate for AdaptiveIconDrawable's overscan while using the ROM's current mask.
                float inset = AdaptiveIconDrawable.getExtraInsetFraction();
                p.args[0] = new AdaptiveIconDrawable(new ColorDrawable(Color.TRANSPARENT),
                    new InsetDrawable(new BitmapDrawable(context.getResources(), image), inset / (1 + 2 * inset)));
                p.args[1] = image;
            }
        });
        Class<?> launcher = findClass(HOME + "launcher.BaseLauncher", loader);
        findAndHookMethod(util, "goToThemePick", launcher, shortcut, new XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam p) {
                try {
                    SharedPreferences prefs = preferences();
                    if (prefs == null) return;
                    open((Activity) p.args[0], p.args[1], prefs);
                    p.setResult(null);
                } catch (Throwable error) { HookLog.error("desktop editor", error); }
            }
        });
        findAndHookMethod(util, "showBigIconEntrance", launcher, HOME + "model.api.ItemInfo", new XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam p) {
                Object info = p.args[1];
                if (shortcut.isInstance(info) && Boolean.TRUE.equals(callMethod(info, "isApplication"))
                        && callMethod(info, "getComponentName") != null) p.setResult(true);
            }
        });
        HookLog.info("desktop icons ready");
    }

    private static String key(ComponentName app, UserHandle user) {
        return user + ":" + app.flattenToString();
    }

    private String viewKey(View view) {
        Object info = view.getTag();
        if (!shortcut.isInstance(info) || getIntField(info, "itemType") != 0) return null;
        ComponentName app = (ComponentName) callMethod(info, "getComponentName");
        return app == null ? null : key(app, (UserHandle) callMethod(info, "getUser"));
    }

    private static IconSize sizeOf(Object info) {
        return IconSize.of(getIntField(info, "spanX"), getIntField(info, "spanY"));
    }

    private void open(Activity launcher, Object info, SharedPreferences prefs) {
        ComponentName app = (ComponentName) callMethod(info, "getComponentName");
        UserHandle user = (UserHandle) callMethod(info, "getUser");
        String key = key(app, user);
        Object mode = callStaticMethod(findClass(HOME + "launcher.allapps.LauncherModeController", loader), "getCurrentMode");
        boolean systemIcon = (int) callMethod(info, "getIconType") != 8;
        Intent intent = new Intent("miui.intent.action.THEME_PICK_LARGEICON")
            .addCategory(Intent.CATEGORY_DEFAULT)
            .setClassName("com.android.thememanager", ThemeIconEditor.PICKER)
            .putExtra("packageName", app.getPackageName()).putExtra("activityName", app.getClassName())
            .putExtra("launcherMode", (String) callMethod(mode, "getModeName"))
            .putExtra("isDualApp", !Process.myUserHandle().equals(user))
            .putExtra("isDefault", systemIcon || prefs.contains(key + "#active"))
            .putExtra("hnSize", sizeOf(info).span).putExtra("hnName", prefs.getString(key, ""))
            .putExtra("hnNative", !systemIcon && !prefs.contains(key + "#active"))
            .putExtra(SESSION, remote(session(app, user, key)));
        launcher.startActivity(intent, ActivityOptions.makeBasic().setShareIdentityEnabled(true).toBundle());
    }

    // Bundle records the concrete Parcelable class name. The other host can only load the
    // platform ResultReceiver, not an anonymous subclass from the module's class loader.
    static ResultReceiver remote(ResultReceiver receiver) {
        Parcel parcel = Parcel.obtain();
        try {
            receiver.writeToParcel(parcel, 0);
            parcel.setDataPosition(0);
            return ResultReceiver.CREATOR.createFromParcel(parcel);
        } finally {
            parcel.recycle();
        }
    }

    private static IconLibrary library(SharedPreferences prefs, String id) throws JSONException {
        return IconLibrary.decode(prefs.getString(id + "#icons", null), prefs.getString(id, null));
    }

    private ResultReceiver session(ComponentName app, UserHandle user, String key) {
        return new ResultReceiver(worker) {
            private final Map<String, Bitmap> staged = new HashMap<>();

            @Override protected void onReceiveResult(int code, Bundle data) {
                ResultReceiver reply = data.getParcelable("reply", ResultReceiver.class);
                try {
                    // Keep each Binder transaction to one crop. Only the final save writes files.
                    if (code == STAGE) {
                        staged.put(data.getString("id"), data.getParcelable("image", Bitmap.class));
                        return;
                    }
                    if (code == IMAGE) {
                        String id = IconSize.parse(data.getString("size")).key(key);
                        for (String file : library(preferences(), id).names.keySet()) {
                            Bundle image = new Bundle();
                            image.putString("id", file);
                            image.putParcelable("image", readFile(file));
                            reply.send(IMAGE, image);
                        }
                        return;
                    }
                    if (code == LOAD) {
                        SharedPreferences prefs = preferences();
                        Bundle libraries = new Bundle();
                        for (IconSize size : IconSize.values()) {
                            libraries.putString(size.span, library(prefs, size.key(key)).encode());
                        }
                        reply.send(LOAD, libraries);
                        return;
                    }
                    if (code != SAVE && code != NATIVE) return;
                    apply(app, user, key, code, data, staged);
                    staged.clear();
                    if (reply != null) reply.send(SAVE, Bundle.EMPTY);
                } catch (Throwable error) {
                    HookLog.error("desktop icon update", error);
                    if (reply != null) reply.send(-1, Bundle.EMPTY);
                    else main.post(() -> Toast.makeText(context, "桌面图标更新失败", Toast.LENGTH_SHORT).show());
                }
            }
        };
    }

    private void apply(ComponentName app, UserHandle user, String key, int code, Bundle data,
                       Map<String, Bitmap> staged) throws Exception {
        Object all = callStaticMethod(util, "getShortcutOfSamePackageToConvert", app.getPackageName(), app.getClassName());
        List<Object> items = new ArrayList<>();
        if (all instanceof List<?> list) {
            for (Object info : list) if (user.equals(callMethod(info, "getUser"))) items.add(info);
        }
        if (items.isEmpty()) throw new IllegalStateException("No desktop shortcut");
        IconSize selected = IconSize.parse(data.getString("size"));
        SharedPreferences prefs = preferences();
        if (prefs == null) throw new IllegalStateException("User locked");
        SharedPreferences.Editor editor = prefs.edit();
        String name = data.getString("name", "").trim();
        if (name.isEmpty()) editor.remove(key);
        else editor.putString(key, name);
        List<String> obsolete = new ArrayList<>();
        List<String> created = new ArrayList<>();
        try {
            for (IconSize size : IconSize.values()) {
                if (!data.containsKey(size.span)) continue;
                String id = size.key(key);
                IconLibrary previous = library(prefs, id);
                IconLibrary next = IconLibrary.decode(data.getString(size.span), null);
                IconLibrary stored = new IconLibrary();
                for (var entry : next.names.entrySet()) {
                    String token = entry.getKey();
                    String file = token;
                    // Only reuse files already belonging to this user, component and size.
                    if (!previous.names.containsKey(token)) {
                        Bitmap image = staged.get(token);
                        if (image == null) throw new IOException("Missing icon crop");
                        file = write(image);
                        created.add(file);
                    }
                    stored.names.put(file, entry.getValue());
                    if (token.equals(next.selected)) stored.selected = file;
                }
                previous.names.keySet().removeAll(stored.names.keySet());
                obsolete.addAll(previous.names.keySet());
                editor.putString(id + "#icons", stored.encode());
                // Keep the active filename directly accessible on the launcher rendering path.
                editor.putString(id, stored.selected);
            }
            if (code == SAVE) editor.putString(key + "#active", selected.span);
            else editor.remove(key + "#active");
        } catch (Exception error) {
            for (String file : created) deleteIcon(file);
            throw error;
        }
        if (!editor.commit()) throw new IOException("Icon preferences");
        // Only the span is needed to preserve the grid before unlock. Never copy names or photos.
        SharedPreferences.Editor layout = bootLayout().edit();
        if (code == SAVE && selected != IconSize.SMALL) layout.putString(key + "#active", selected.span);
        else layout.remove(key + "#active");
        layout.apply();
        for (String old : obsolete) deleteIcon(old);
        Object first = items.get(0);
        if (code == SAVE && (sizeOf(first) != selected || (int) callMethod(first, "getIconType") == 8)) {
            boolean small = selected == IconSize.SMALL;
            Object companion = getStaticObjectField(findClass(HOME + "model.api.IModel", loader), "Companion");
            Object icons = callMethod(callMethod(companion, "getInstance"), "getIconCache");
            // updateBigIcons inserts into the primary user's cache even when editing a dual app.
            callMethod(icons, "updateBigIcons", app, small || !Process.myUserHandle().equals(user)
                ? null : largeIcon(app, user, key, selected));
            Object controller = newInstance(findClass(HOME + "launcher.bigicon.BigIconConvertSizeController", loader));
            callMethod(controller, "convertAppIconSize", items, selected.span, "", small);
        } else {
            main.post(() -> {
                try {
                    Object launcher = callStaticMethod(findClass(HOME + "launcher.Application", loader), "getLauncher");
                    if (launcher != null) for (Object item : items) callMethod(item, "updateIcon", launcher);
                } catch (Throwable error) { HookLog.error("desktop refresh", error); }
            });
        }
    }

    private Pair<Drawable, Integer> largeIcon(ComponentName app, UserHandle user, String key, IconSize size) throws Exception {
        Bitmap image = read(size.key(key));
        if (image == null) {
            Drawable original = context.getPackageManager().getActivityIcon(app);
            image = Bitmap.createBitmap(size.x * 192, size.y * 192, Bitmap.Config.ARGB_8888);
            android.graphics.Canvas canvas = new android.graphics.Canvas(image);
            canvas.drawColor(Color.WHITE);
            int side = Math.min(image.getWidth(), image.getHeight());
            int left = (image.getWidth() - side) / 2, top = (image.getHeight() - side) / 2;
            original.setBounds(left, top, left + side, top + side);
            original.draw(canvas);
        }
        Object utils = getStaticObjectField(findClass(HOME + "common.utils.BigIconUtils", loader), "INSTANCE");
        Drawable result = (Drawable) callMethod(utils, "getCroppedBigIconDrawable",
            new BitmapDrawable(context.getResources(), image), user, size.x, size.y, 1, context);
        return Pair.create(result, 1);
    }

    private Bitmap read(String id) {
        SharedPreferences prefs = preferences();
        if (prefs == null) return null;
        return readFile(prefs.getString(id, null));
    }

    private void deleteIcon(String file) {
        cache.remove(file);
        context.deleteFile(file);
    }

    private Bitmap readFile(String file) {
        if (file == null) return null;
        Bitmap image = cache.get(file);
        if (image == null) {
            image = BitmapFactory.decodeFile(context.getFileStreamPath(file).getAbsolutePath());
            if (image != null) cache.put(file, image);
        }
        return image;
    }

    private String write(Bitmap image) throws IOException {
        String file = "hypernova-icon-" + UUID.randomUUID() + ".png";
        try (FileOutputStream out = context.openFileOutput(file, Context.MODE_PRIVATE)) {
            if (!image.compress(Bitmap.CompressFormat.PNG, 100, out)) throw new IOException("Icon encode");
        } catch (IOException error) {
            context.deleteFile(file);
            throw error;
        }
        cache.put(file, image);
        return file;
    }
}
