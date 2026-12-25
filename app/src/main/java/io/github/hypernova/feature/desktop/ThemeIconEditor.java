// SPDX-License-Identifier: GPL-3.0-only
package io.github.hypernova.feature.desktop;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.ComponentName;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.ImageDecoder;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.ResultReceiver;
import android.provider.MediaStore;
import android.text.InputFilter;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.style.ForegroundColorSpan;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import de.robv.android.xposed.XC_MethodHook;
import io.github.hypernova.feature.xiaoai.XiaoAiAvatarCropView;
import io.github.hypernova.hook.HookLog;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import org.json.JSONException;

import static android.view.ViewGroup.LayoutParams.MATCH_PARENT;
import static android.view.ViewGroup.LayoutParams.WRAP_CONTENT;
import static de.robv.android.xposed.XposedHelpers.*;

public final class ThemeIconEditor {
    static final String PICKER = "com.android.thememanager.activity.LargeIconPickerActivity";
    private static final String DEFAULT = "default_large_icon_product_id";
    private static final String FRAGMENT = "com.android.thememanager.activity.LargeIconPickerFragment";
    private static final String HEADER = "com.android.thememanager.view.largeicon.LargeIconHeaderView";
    private static final int PICK = 0x484e, BLUE = 0xff3984ff;
    // Host IDs from the Theme Manager APK verified by DeviceProfile.
    private static final int CONFIRM = 0x7f0b0276, CONTAINER = 0x7f0b0279, SCROLL_LAYOUT = 0x7f0b081b;
    private static final int HEADER_VIEW = 0x7f0b0454, SELECTOR = 0x7f0b0581, PURCHASED = 0x7f0b0764;
    private static final int NOT_SUPPORTED = 0x7f0b06b7;
    private static final int DIALOG_THEME = 0x7f130019; // AlertDialog.Theme.DayNight
    private static final int DIALOG_INSET = 0x7f070f1d; // miuix_appcompat_dialog_button_panel_horizontal_margin
    private final Activity activity;
    private final ResultReceiver session;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final EnumMap<IconSize, IconLibrary> libraries = new EnumMap<>(IconSize.class);
    private final EnumSet<IconSize> requested = EnumSet.noneOf(IconSize.class);
    private final Map<String, Bitmap> images = new HashMap<>();
    private final Map<String, ImageView> thumbnails = new HashMap<>();
    private final Set<String> added = new HashSet<>();
    private final EnumSet<IconSize> changed = EnumSet.noneOf(IconSize.class);
    private EditText name;
    private final Drawable original;
    private final int muted, surface;
    private IconSize size, picking;
    private boolean nativeIcon, loaded, saving;
    private View header, selector, previewBox, fallback;
    private LinearLayout sizes, available;
    private final EnumMap<IconSize, Tile> sizeTiles = new EnumMap<>(IconSize.class);
    private ImageView preview;

    private record Tile(LinearLayout layout, FrameLayout border, TextView caption) {}

    private static ThemeIconEditor editor(Object host) {
        return host == null ? null : (ThemeIconEditor) getAdditionalInstanceField(host, DesktopIconHook.SESSION);
    }

    public static void install(ClassLoader loader) {
        Class<?> picker = findClass(PICKER, loader);
        XC_MethodHook start = new XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam p) throws Throwable {
                Activity host = (Activity) p.thisObject;
                ThemeIconEditor previous = editor(host);
                removeAdditionalInstanceField(host, DesktopIconHook.SESSION);
                if (previous != null && previous.header != null) removeAdditionalInstanceField(previous.header, DesktopIconHook.SESSION);
                if (previous != null && previous.fallback != null) {
                    ((ViewGroup) host.findViewById(CONTAINER)).removeView(previous.fallback);
                }
                boolean fresh = "onCreate".equals(p.method.getName());
                Intent intent = fresh ? host.getIntent() : (Intent) p.args[0];
                if (!intent.hasExtra(DesktopIconHook.SESSION)) return;
                String caller = fresh ? host.getLaunchedFromPackage() : host.getCurrentCaller().getPackage();
                if (!"com.miui.home".equals(caller)) return;
                ResultReceiver session = intent.getParcelableExtra(DesktopIconHook.SESSION, ResultReceiver.class);
                if (session != null) setAdditionalInstanceField(host, DesktopIconHook.SESSION,
                    new ThemeIconEditor(host, intent, session));
            }
        };
        findAndHookMethod(picker, "onCreate", Bundle.class, start);
        findAndHookMethod(picker, "onNewIntent", Intent.class, start);
        findAndHookMethod(picker, "onDestroy", new XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam p) {
                ThemeIconEditor e = editor(p.thisObject);
                if (e != null && e.header != null) removeAdditionalInstanceField(e.header, DesktopIconHook.SESSION);
                removeAdditionalInstanceField(p.thisObject, DesktopIconHook.SESSION);
            }
        });
        // The local default tile clears the selection without deleting saved crops.
        findAndHookMethod(FRAGMENT, loader, "mkmm", List.class, new XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam p) {
                if (editor(callMethod(p.thisObject, "getActivity")) == null || !(p.args[0] instanceof List<?> list)) return;
                ArrayList<?> purchased = new ArrayList<>(list);
                purchased.removeIf(item -> DEFAULT.equals(getObjectField(item, "id")));
                p.args[0] = purchased;
            }
        });
        findAndHookMethod(FRAGMENT, loader,
            "onViewCreated", View.class, Bundle.class, new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    ThemeIconEditor e = editor(callMethod(p.thisObject, "getActivity"));
                    if (e != null && !p.hasThrowable()) e.attach((View) p.args[0]);
                }
            });
        // Apps absent from the theme catalogue normally get an "unsupported" message.
        findAndHookMethod(picker, "o05", "g1.toq", new XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam p) {
                ThemeIconEditor e = editor(p.thisObject);
                if (e == null) return;
                if (e.fallback == null) e.attach(null);
                View notice = e.activity.findViewById(NOT_SUPPORTED);
                if (notice != null) notice.setVisibility(View.GONE);
                p.setResult(null);
            }
        });
        findAndHookMethod(HEADER, loader, "ltg8", "com.android.thememanager.view.ek5k", new XC_MethodHook() {
            @Override protected void afterHookedMethod(MethodHookParam p) {
                ThemeIconEditor e = editor(p.thisObject);
                if (e == null || e.header != p.thisObject || p.args[0] == null) return;
                Object element = getObjectField(p.args[0], "zy");
                if (element == null) return;
                boolean stock = DEFAULT.equals(getObjectField(element, "id"));
                if (stock && !e.nativeIcon) return; // Initial default binding must not clear a saved crop.
                e.nativeIcon = !stock;
                if (!stock) {
                    int type = getIntField(p.args[0], "k");
                    if (type >= 1 && type <= 4) e.size = IconSize.values()[type - 1];
                }
                e.refresh();
            }
        });
        findAndHookMethod(picker, "dxef", "com.android.thememanager.basemodule.base.n", new XC_MethodHook() {
            @Override protected void afterHookedMethod(MethodHookParam p) {
                ThemeIconEditor e = editor(p.thisObject);
                if (e != null && !e.nativeIcon) e.enableConfirm();
            }
        });
        findAndHookMethod(picker, "onClick", View.class, new XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam p) {
                ThemeIconEditor e = editor(p.thisObject);
                if (e == null || ((View) p.args[0]).getId() != CONFIRM || e.preview == null) return;
                if (!e.nativeIcon) p.setResult(null);
                if (e.loaded && !e.saving) e.save();
            }
        });
        findAndHookMethod(picker, "onActivityResult", int.class, int.class, Intent.class, new XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam p) {
                ThemeIconEditor e = editor(p.thisObject);
                if (e == null || (int) p.args[0] != PICK || e.picking == null) return;
                p.setResult(null);
                IconSize target = e.picking;
                e.picking = null;
                Intent data = (Intent) p.args[2];
                if ((int) p.args[1] == Activity.RESULT_OK && data != null && data.getData() != null) {
                    e.decode(data.getData(), target);
                }
            }
        });
        HookLog.info("theme icon editor ready");
    }

    private ThemeIconEditor(Activity host, Intent intent, ResultReceiver session) throws Exception {
        this.activity = host;
        this.session = session;
        for (IconSize s : IconSize.values()) libraries.put(s, new IconLibrary());
        size = IconSize.parse(intent.getStringExtra("hnSize"));
        nativeIcon = intent.getBooleanExtra("hnNative", false);
        ComponentName app = new ComponentName(intent.getStringExtra("packageName"), intent.getStringExtra("activityName"));
        original = host.getPackageManager().getActivityIcon(app);
        boolean night = (host.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
            == Configuration.UI_MODE_NIGHT_YES;
        muted = night ? 0xffb4b4be : 0xff8b8c97;
        surface = night ? 0xff323238 : 0xfff5f5f8;
        Bundle request = new Bundle();
        request.putParcelable("reply", DesktopIconHook.remote(reply));
        session.send(DesktopIconHook.LOAD, request);
    }

    private void createNameField() {
        name = new EditText(activity);
        name.setSingleLine();
        name.setHint("自定义名称");
        name.setContentDescription("自定义名称，留空恢复应用原名");
        name.setText(activity.getIntent().getStringExtra("hnName"));
        name.setTextSize(16);
        name.setGravity(Gravity.CENTER);
        name.setBackground(box(surface, false));
        name.setPadding(dp(12), 0, dp(12), 0);
    }

    private final ResultReceiver reply = new ResultReceiver(main) {
        @Override protected void onReceiveResult(int code, Bundle data) {
            if (!active()) return;
            if (code == DesktopIconHook.LOAD) {
                try {
                    for (IconSize s : IconSize.values()) {
                        libraries.put(s, IconLibrary.decode(data.getString(s.span), null));
                    }
                } catch (JSONException error) {
                    HookLog.error("desktop icon list", error);
                    message("无法读取已有图标");
                    return;
                }
                loaded = true;
                if (preview != null) refresh();
            } else if (code == DesktopIconHook.IMAGE) {
                String id = data.getString("id");
                Bitmap image = data.getParcelable("image", Bitmap.class);
                images.put(id, image);
                ImageView thumbnail = thumbnails.get(id);
                if (thumbnail != null) thumbnail.setImageBitmap(image);
                if (preview != null && id.equals(libraries.get(size).selected)) refreshPreview();
            } else if (code == DesktopIconHook.SAVE) {
                callMethod(activity, "nsb");
            } else {
                saving = false;
                enableConfirm();
                message("未能保存，请重新打开桌面编辑页");
            }
        }
    };

    private boolean active() {
        return !activity.isFinishing() && !activity.isDestroyed() && editor(activity) == this;
    }

    private void save() {
        Bundle data = new Bundle();
        data.putString("name", name.getText().toString().trim());
        for (String id : added) {
            Bundle crop = new Bundle();
            crop.putString("id", id);
            crop.putParcelable("image", images.get(id));
            session.send(DesktopIconHook.STAGE, crop);
        }
        for (IconSize s : changed) data.putString(s.span, libraries.get(s).encode());
        if (nativeIcon) {
            session.send(DesktopIconHook.NATIVE, data);
            return;
        }
        saving = true;
        enableConfirm();
        data.putString("size", size.span);
        data.putParcelable("reply", DesktopIconHook.remote(reply));
        session.send(DesktopIconHook.SAVE, data);
    }

    private void enableConfirm() {
        View confirm = activity.findViewById(CONFIRM);
        if (confirm != null && preview != null) {
            confirm.setVisibility(View.VISIBLE);
            confirm.setEnabled(loaded && !saving);
        }
    }

    private void attach(View root) {
        if (name == null) createNameField();
        if (header != null) removeAdditionalInstanceField(header, DesktopIconHook.SESSION);
        header = null;
        LinearLayout content;
        LinearLayout top;
        if (root == null) {
            nativeIcon = false;
            ScrollView scroll = new ScrollView(activity);
            content = column();
            top = content;
            scroll.addView(content, MATCH_PARENT, WRAP_CONTENT);
            ((ViewGroup) activity.findViewById(CONTAINER)).addView(scroll, MATCH_PARENT, MATCH_PARENT);
            fallback = scroll;
        } else {
            top = (LinearLayout) root;
            content = root.findViewById(SCROLL_LAYOUT);
            header = root.findViewById(HEADER_VIEW);
            selector = root.findViewById(SELECTOR);
            if (fallback != null) {
                ((ViewGroup) activity.findViewById(CONTAINER)).removeView(fallback);
                fallback = null;
            }
            setAdditionalInstanceField(header, DesktopIconHook.SESSION, this);
        }
        FrameLayout frame = new FrameLayout(activity);
        previewBox = frame;
        preview = new ImageView(activity);
        preview.setClipToOutline(true);
        preview.setBackground(box(surface, false));
        frame.addView(preview, new FrameLayout.LayoutParams(dp(56), dp(56), Gravity.CENTER));
        top.addView(frame, 0, new LinearLayout.LayoutParams(MATCH_PARENT, dp(136)));
        int index = top == content ? 1 : 0;
        LinearLayout.LayoutParams field = new LinearLayout.LayoutParams(MATCH_PARENT, dp(46));
        field.setMargins(dp(22), 0, dp(22), dp(12));
        if (name.getParent() instanceof ViewGroup old) old.removeView(name);
        content.addView(name, index++, field);

        sizes = column();
        sizes.addView(label("图标尺寸"));
        LinearLayout row = new LinearLayout(activity);
        sizes.addView(row, MATCH_PARENT, WRAP_CONTENT);
        for (IconSize s : IconSize.values()) {
            View shape = new View(activity);
            shape.setBackground(box(0x35858ba6, false));
            Tile tile = tile(s.span, shape, 23 * s.x, 23 * s.y);
            sizeTiles.put(s, tile);
            tile.layout.setOnClickListener(v -> {
                size = s;
                nativeIcon = false;
                refresh();
            });
            row.addView(tile.layout, new LinearLayout.LayoutParams(0, WRAP_CONTENT, 1));
        }
        content.addView(sizes, index, new LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT));
        available = column();
        if (root == null) {
            content.addView(label("已有图标"));
            content.addView(available, MATCH_PARENT, WRAP_CONTENT);
        } else {
            int position = content.indexOfChild(root.findViewById(PURCHASED));
            content.addView(available, position, new LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT));
        }
        refresh();
    }

    private void showIcons() {
        IconLibrary library = libraries.get(size);
        if (loaded && requested.add(size) && !library.names.isEmpty()) {
            Bundle request = new Bundle();
            request.putString("size", size.span);
            request.putParcelable("reply", DesktopIconHook.remote(reply));
            session.send(DesktopIconHook.IMAGE, request);
        }
        available.removeAllViews();
        thumbnails.clear();
        ImageView system = new ImageView(activity);
        system.setImageDrawable(original);
        Tile reset = tile("默认图标", system, 54, 54);
        reset.layout.setOnClickListener(v -> select(null));
        append(reset, !nativeIcon && library.selected == null);
        for (var entry : library.names.entrySet()) {
            String id = entry.getKey();
            ImageView image = new ImageView(activity);
            image.setClipToOutline(true);
            image.setBackground(box(surface, false));
            image.setImageBitmap(images.get(id));
            thumbnails.put(id, image);
            int longest = Math.max(size.x, size.y);
            Tile icon = tile(entry.getValue(), image, 54 * size.x / longest, 54 * size.y / longest);
            icon.layout.setOnClickListener(v -> select(id));
            icon.layout.setOnLongClickListener(v -> {
                manageIcon(id);
                return true;
            });
            append(icon, !nativeIcon && id.equals(library.selected));
        }
        ImageView plus = new ImageView(activity);
        plus.setImageDrawable(plusIcon());
        plus.setScaleType(ImageView.ScaleType.CENTER);
        Tile add = tile("自定义图标", plus, 54, 54);
        add.layout.setOnClickListener(v -> pick());
        append(add, false);
    }

    private void append(Tile tile, boolean selected) {
        int rows = available.getChildCount();
        LinearLayout row = rows == 0 ? null : (LinearLayout) available.getChildAt(rows - 1);
        if (row == null || row.getChildCount() == 4) {
            row = new LinearLayout(activity);
            row.setWeightSum(4);
            available.addView(row, MATCH_PARENT, WRAP_CONTENT);
        }
        highlight(tile, selected);
        row.addView(tile.layout, new LinearLayout.LayoutParams(0, WRAP_CONTENT, 1));
    }

    private void select(String id) {
        libraries.get(size).selected = id;
        nativeIcon = false;
        changed.add(size);
        refresh();
    }

    private Object iconDialog(String title) {
        Class<?> builder = findClass("miuix.appcompat.app.ki$k", activity.getClassLoader());
        Object dialog = newInstance(builder, activity, DIALOG_THEME);
        callMethod(dialog, "setTitle", title);
        callMethod(dialog, "setNegativeButton", "取消", null);
        return dialog;
    }

    private LinearLayout dialogContent() {
        LinearLayout content = column();
        int inset = activity.getResources().getDimensionPixelSize(DIALOG_INSET);
        content.setPadding(inset, 0, inset, 0);
        content.setGravity(Gravity.CENTER_HORIZONTAL);
        return content;
    }

    private void manageIcon(String id) {
        IconLibrary library = libraries.get(size);
        Object menu = iconDialog(library.names.get(id));
        callMethod(menu, "setActionSheetEnabled", true);
        SpannableString delete = new SpannableString("删除");
        delete.setSpan(new ForegroundColorSpan(0xffff4d4f), 0, delete.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        DialogInterface.OnClickListener action = (dialog, which) -> {
            if (!active()) return;
            if (which == 0) {
                nameIcon(size, id, null);
            } else if (which == 1) {
                library.remove(id);
                added.remove(id);
                images.remove(id);
                changed.add(size);
                refresh();
            }
        };
        callMethod(menu, "setItems", new CharSequence[]{"重命名", delete}, action);
        callMethod(menu, "show");
    }

    private void nameIcon(IconSize target, String id, Bitmap crop) {
        IconLibrary library = libraries.get(target);
        Object builder = iconDialog(id == null ? "添加图标" : "重命名图标");
        Context context = (Context) callMethod(builder, "getContext");
        EditText field = (EditText) newInstance(findClass("miuix.androidbasewidget.widget.ClearableEditText",
            activity.getClassLoader()), context);
        field.setSingleLine();
        field.setFilters(new InputFilter[]{new InputFilter.LengthFilter(32)});
        field.setHint("图标名称");
        field.setText(id == null ? "自定义图标" : library.names.get(id));
        field.setSelectAllOnFocus(true);
        LinearLayout content = dialogContent();
        Bitmap image = id == null ? crop : images.get(id);
        if (image != null) {
            ImageView sample = new ImageView(activity);
            sample.setBackground(box(surface, false));
            sample.setClipToOutline(true);
            sample.setImageBitmap(image);
            int unit = dp(64) / Math.max(target.x, target.y);
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(unit * target.x, unit * target.y);
            params.bottomMargin = dp(16);
            content.addView(sample, params);
        }
        content.addView(field, MATCH_PARENT, WRAP_CONTENT);
        DialogInterface.OnClickListener confirm = (dialog, which) -> {
            if (!active()) return;
            String label = field.getText().toString().trim();
            if (label.isEmpty()) label = "自定义图标";
            if (id == null) {
                library.add(label);
                images.put(library.selected, crop);
                added.add(library.selected);
                size = target;
                nativeIcon = false;
            } else {
                library.names.put(id, label);
            }
            changed.add(target);
            refresh();
        };
        callMethod(builder, "setView", content);
        callMethod(builder, "setPositiveButton", id == null ? "添加" : "确定", confirm);
        callMethod(builder, "show");
    }

    private LinearLayout column() {
        LinearLayout layout = new LinearLayout(activity);
        layout.setOrientation(LinearLayout.VERTICAL);
        return layout;
    }

    private TextView label(String text) {
        TextView view = new TextView(activity);
        view.setText(text);
        view.setTextSize(14);
        view.setTextColor(muted);
        view.setPadding(dp(24), dp(10), 0, dp(10));
        return view;
    }

    private Tile tile(String caption, View image, int width, int height) {
        LinearLayout tile = column();
        tile.setGravity(Gravity.CENTER_HORIZONTAL);
        FrameLayout border = new FrameLayout(activity);
        border.addView(image, new FrameLayout.LayoutParams(dp(width), dp(height), Gravity.CENTER));
        tile.addView(border, dp(74), dp(74));
        TextView text = label(caption);
        text.setTextSize(12);
        text.setSingleLine();
        text.setEllipsize(TextUtils.TruncateAt.END);
        text.setMaxWidth(dp(80));
        text.setGravity(Gravity.CENTER);
        text.setPadding(0, dp(6), 0, dp(8));
        tile.addView(text);
        return new Tile(tile, border, text);
    }

    private GradientDrawable box(int color, boolean selected) {
        GradientDrawable background = new GradientDrawable();
        background.setColor(color);
        background.setCornerRadius(dp(15));
        if (selected) background.setStroke(dp(2), BLUE);
        return background;
    }

    private void highlight(Tile tile, boolean selected) {
        tile.layout.setSelected(selected);
        tile.border.setBackground(box(surface, selected));
        tile.caption.setTextColor(selected ? BLUE : muted);
        tile.layout.setEnabled(loaded && !saving);
    }

    private Drawable plusIcon() {
        GradientDrawable horizontal = box(BLUE, false);
        GradientDrawable vertical = box(BLUE, false);
        horizontal.setSize(dp(24), dp(2));
        vertical.setSize(dp(2), dp(24));
        LayerDrawable plus = new LayerDrawable(new Drawable[]{horizontal, vertical});
        plus.setLayerGravity(0, Gravity.CENTER);
        plus.setLayerGravity(1, Gravity.CENTER);
        return plus;
    }

    private void refresh() {
        if (header != null) {
            header.setVisibility(nativeIcon ? View.VISIBLE : View.GONE);
            selector.setVisibility(nativeIcon ? View.VISIBLE : View.GONE);
        }
        sizes.setVisibility(nativeIcon ? View.GONE : View.VISIBLE);
        previewBox.setVisibility(nativeIcon ? View.GONE : View.VISIBLE);
        for (IconSize s : IconSize.values()) highlight(sizeTiles.get(s), s == size);
        showIcons();
        refreshPreview();
        if (!nativeIcon) enableConfirm();
    }

    private void refreshPreview() {
        Bitmap image = images.get(libraries.get(size).selected);
        preview.setLayoutParams(new FrameLayout.LayoutParams(dp(56 * size.x), dp(56 * size.y), Gravity.CENTER));
        preview.setScaleType(image == null ? ImageView.ScaleType.FIT_CENTER : ImageView.ScaleType.FIT_XY);
        if (image == null) {
            preview.setImageDrawable(original.getConstantState() == null ? original : original.getConstantState().newDrawable());
        } else {
            preview.setImageBitmap(image);
        }
    }

    private int dp(int value) {
        return Math.round(activity.getResources().getDisplayMetrics().density * value);
    }

    private void message(String text) {
        Toast.makeText(activity, text, Toast.LENGTH_SHORT).show();
    }

    private void pick() {
        picking = size;
        Intent intent = new Intent(MediaStore.ACTION_PICK_IMAGES).setType("image/*");
        try {
            activity.startActivityForResult(intent, PICK);
        } catch (ActivityNotFoundException missing) {
            try {
                activity.startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT)
                    .addCategory(Intent.CATEGORY_OPENABLE).setType("image/*"), PICK);
            } catch (ActivityNotFoundException unavailable) {
                picking = null;
                message("未找到图片选择器");
            }
        }
    }

    private void decode(Uri uri, IconSize target) {
        new Thread(() -> {
            try {
                Bitmap photo = ImageDecoder.decodeBitmap(ImageDecoder.createSource(activity.getContentResolver(), uri),
                    (decoder, info, source) -> {
                        decoder.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
                        int max = Math.max(info.getSize().getWidth(), info.getSize().getHeight());
                        decoder.setTargetSampleSize(Math.max(1, (max + 2047) / 2048));
                    });
                main.post(() -> { if (active()) crop(photo, target); });
            } catch (IOException | RuntimeException error) {
                HookLog.error("desktop photo", error);
                main.post(() -> { if (active()) message("无法读取这张图片"); });
            }
        }, "HYPERNOVA-photo").start();
    }

    private void crop(Bitmap photo, IconSize target) {
        Object builder = iconDialog("裁剪图标 · " + target.x + "×" + target.y);
        LinearLayout content = dialogContent();
        XiaoAiAvatarCropView view = new XiaoAiAvatarCropView(activity, photo, target.aspect(), false);
        view.setBackground(box(0xff19191c, false));
        view.setClipToOutline(true);
        int height = activity.getResources().getDisplayMetrics().heightPixels;
        content.addView(view, MATCH_PARENT, Math.min(dp(target == IconSize.WIDE ? 248 : 360), height / 2));
        TextView hint = label("拖动调整位置，双指缩放");
        hint.setGravity(Gravity.CENTER);
        hint.setPadding(0, dp(12), 0, 0);
        content.addView(hint, MATCH_PARENT, WRAP_CONTENT);
        DialogInterface.OnClickListener confirm = (dialog, which) -> {
            if (active()) nameIcon(target, null, view.croppedImage(192 * target.y));
        };
        callMethod(builder, "setView", content);
        callMethod(builder, "setPositiveButton", "完成", confirm);
        callMethod(builder, "show");
    }
}
