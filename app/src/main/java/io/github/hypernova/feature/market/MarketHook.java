// SPDX-License-Identifier: GPL-3.0-only
package io.github.hypernova.feature.market;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.view.View;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XC_MethodReplacement;
import de.robv.android.xposed.XposedHelpers;
import io.github.hypernova.compat.DeviceProfile;
import io.github.hypernova.config.Feature;
import io.github.hypernova.hook.HookLog;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONObject;

public final class MarketHook {
    public static final String PACKAGE = "com.xiaomi.market";
    private static final String GUIDE = PACKAGE + ".business_ui.search.NativeSearchGuideFragment";
    private static final String UPDATE_V2 = "ui.update.UpdateListV2Fragment";
    private static final String DETAIL_V3 = "business_ui.detail.AppDetailFragmentV3";
    private static final String DETAIL_V2 = "ui.detail.AppDetailFragmentV2";
    private final ClassLoader loader;

    private MarketHook(ClassLoader loader) { this.loader = loader; }

    public static void install(Context context, ClassLoader loader, SharedPreferences prefs) throws Exception {
        Set<Feature> enabled = EnumSet.noneOf(Feature.class);
        for (Feature feature : Feature.values()) {
            if (feature.packages.contains(PACKAGE) && prefs.getBoolean(feature.key, false)) enabled.add(feature);
        }
        if (enabled.isEmpty()) return;
        if (!DeviceProfile.verify(context, PACKAGE)) {
            HookLog.info("market UNSUPPORTED APK");
            return;
        }
        MarketHook market = new MarketHook(loader);
        boolean ads = enabled.contains(Feature.MARKET_ADS);
        boolean search = enabled.contains(Feature.MARKET_SEARCH);
        boolean results = enabled.contains(Feature.MARKET_SEARCH_RECS);
        if (ads || search || results) market.cards(ads, search, results);
        if (enabled.contains(Feature.MARKET_INSTALL_RECS)) market.installRecommendations();
        if (ads) market.ads();
        if (enabled.contains(Feature.MARKET_DETAIL)) market.detail();
        if (enabled.contains(Feature.MARKET_SECOND_FLOOR)) market.secondFloor();
        if (enabled.contains(Feature.MARKET_DOWNLOAD_RECS)) market.downloadRecommendations();
        if (enabled.contains(Feature.MARKET_UPDATE_RECS)) market.updateRecommendations();
        if (enabled.contains(Feature.MARKET_UPDATE_ALL)) market.batchUpdates();
        if (enabled.stream().anyMatch(feature -> feature.key.startsWith("market_hide_"))) market.navigation(enabled);
        HookLog.info("market enabled " + enabled);
    }

    private void hook(String owner, String method, Object... signature) {
        try {
            XposedHelpers.findAndHookMethod(PACKAGE + "." + owner, loader, method, signature);
        } catch (Throwable error) {
            HookLog.error("market " + owner + "." + method, error);
        }
    }

    private void installRecommendations() {
        // This overload fetches the inline recommendations after a tap, independently of the download.
        hook("common.component.app_suggest_view.AppSuggestViewModel", "fetchSuggestApps",
            PACKAGE + ".common.component.componentbeans.AppInfoNative", PACKAGE + ".ui.BaseFragment",
            List.class, "f5.a", XC_MethodReplacement.returnConstant(null));
    }

    private void cards(boolean ads, boolean search, boolean results) {
        hook("common.utils.ComponentParserKt", "getComponentList",
            PACKAGE + ".common.component.base.INativeFragmentContext", Context.class,
            JSONArray.class, int.class, HashMap.class, new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam param) throws Throwable {
                    // Upgrade data is assembled separately from the local package list.
                    Object fragment = param.args[0];
                    if (fragment != null && (PACKAGE + "." + UPDATE_V2).equals(fragment.getClass().getName())) return;
                    if (!(param.args[2] instanceof JSONArray cards)) return;
                    String page = fragment == null ? "" : fragment.getClass().getName();
                    boolean guide = search && isGuide(fragment);
                    boolean searchPage = page.equals(PACKAGE + ".business_ui.search.NativeSearchResultFragment")
                        || page.equals(PACKAGE + ".business_ui.search.NativeSearchSugFragment");
                    if (results && searchPage) cards = MarketRules.removeSearchRecommendations(cards);
                    if (ads || guide) {
                        String query = searchPage ? (String) XposedHelpers.callMethod(fragment, "getCurrentSearchWord") : null;
                        boolean home = page.startsWith(PACKAGE + ".business_ui.main.home.");
                        cards = MarketRules.filterCards(cards, ads, guide, home, query);
                    }
                    param.args[2] = cards;
                }
            });
        if (!search) return;
        hook("business_ui.main.MarketTabActivity", "fetchSearchHotList", XC_MethodReplacement.returnConstant(null));
        hook("viewmodels.SearchHintResult", "getPopularHints", XC_MethodReplacement.returnConstant(null));
        hook("business_ui.base.NativeFeedFragment", "onRefreshPageData",
            List.class, boolean.class, JSONObject.class, new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam param) throws Throwable {
                    if (isGuide(param.thisObject) && param.args[2] instanceof JSONObject page && page.optBoolean("hasMore")) {
                        param.args[2] = MarketRules.copy(page).put("hasMore", false);
                    }
                }
            });
    }

    private static boolean isGuide(Object fragment) {
        return fragment != null && GUIDE.equals(fragment.getClass().getName());
    }

    private void ads() {
        hook("ui.splash.SplashManager", "canShowSplash", Activity.class, XC_MethodReplacement.returnConstant(false));
        hook("ui.splash.SplashManager", "shownSplashCoverIfNeed", Activity.class, String.class, XC_MethodReplacement.returnConstant(null));
        hook("ui.splash.DetailSplashAdManager", "canRequestSplashAd",
            PACKAGE + ".ui.splash.DetailSplashAdManager$Env", XC_MethodReplacement.returnConstant(false));
        hook("model.RecommendPageController", "needShowFirstRecommend", XC_MethodReplacement.returnConstant(false));
        hook("model.RecommendPageController", "needShowRecallRecommend", Context.class, XC_MethodReplacement.returnConstant(false));
        hook("business_ui.main.MarketTabActivity", "isShowActivePopDialog", XC_MethodReplacement.returnConstant(false));
        hook("model.RefInfo", "getPopAfterDownload", XC_MethodReplacement.returnConstant(null));
        hook("business_ui.main.home.HomeFeatureTabFragment", "tryShowAdDialog", XC_MethodReplacement.returnConstant(null));
    }

    private void detail() {
        hook("ui.PagerTabsInfo", "fromNativeTabs", List.class, new XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam param) {
                if (param.args[0] instanceof List<?> tabs) {
                    param.args[0] = MarketRules.filterTabs(tabs, tab -> MarketRules.isFeatured(
                        (String) XposedHelpers.callMethod(tab, "getTag")));
                }
            }
        });
        // A download in progress can request the removed tab before the pager is created.
        hook(DETAIL_V3, "updatePageTabInfo", new XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam param) {
                String tag = (String) XposedHelpers.getObjectField(param.thisObject, "requestTabTag");
                if (MarketRules.isFeatured(tag)) {
                    XposedHelpers.setObjectField(param.thisObject, "requestTabTag", "native_market_detail");
                }
            }
        });
        XC_MethodHook stopJump = new XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam param) {
                if (MarketRules.isFeatured((String) param.args[0])) param.setResult(null);
            }
        };
        hook(DETAIL_V2, "handleSelectedSubTag", String.class, stopJump);
        hook(DETAIL_V3, "handleSelectedSubTag", String.class, boolean.class, stopJump);
        hook(DETAIL_V3, "getNeedShowRecTab", XC_MethodReplacement.returnConstant(false));
    }

    private void navigation(Set<Feature> enabled) {
        // The cached PageConfig can exist before the module attaches. Filter the actual
        // main wrapper's list before it resolves launch tags and creates its fragments.
        hook("ui.DoubleTabProxyActivityWrapper", "onCreate", Bundle.class, new XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam param) {
                if (!(PACKAGE + ".ui.MainActivityWrapperWithBottomTab").equals(param.thisObject.getClass().getName())) return;
                Object config = XposedHelpers.getObjectField(param.thisObject, "mPageConfig");
                List<?> tabs = (List<?>) XposedHelpers.getObjectField(config, "tabs");
                List<?> kept = MarketRules.filterTabs(tabs, tab -> enabled.contains(MarketRules.navigationOption(
                    String.valueOf(XposedHelpers.callMethod(tab, "getTag")),
                    String.valueOf(XposedHelpers.callMethod(tab, "getTitle")).trim())));
                HookLog.info("market navigation " + tabs.size() + " -> " + kept.size());
                if (kept == tabs) return;
                XposedHelpers.setObjectField(config, "tabs", kept);
                XposedHelpers.setStaticIntField(config.getClass(), "defaultSelectedBottomTabIndex", 0);
                XposedHelpers.setObjectField(config, "defaultSelectedPageTag", null);
                XposedHelpers.callMethod(config, "initDefaultSelectedTab");
                XposedHelpers.callMethod(config, "initDefaultBackPageTag");
            }
        });
        hook("ui.DoubleTabProxyActivityWrapper", "initTab", new XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam param) {
                Object wrapper = param.thisObject;
                int requested = XposedHelpers.getIntField(wrapper, "mRequestedTab");
                if (requested >= (int) XposedHelpers.callMethod(wrapper, "getTabCount")) {
                    XposedHelpers.setIntField(wrapper, "mRequestedTab", -1);
                    XposedHelpers.setIntField(wrapper, "mRequestedSubTab", -1);
                }
            }
        });
    }

    private void secondFloor() {
        // Native home switches back to SwipeRefreshLayout when no second floor is enabled.
        hook("common.component.quick_item.QuickSecondHelper", "shouldHideSecond", XC_MethodReplacement.returnConstant(true));
        hook("ui.SecondFloorSupportedFragment$SecondFloorHelper", "tryEnableSecondFloor", XC_MethodReplacement.returnConstant(null));
    }

    private void downloadRecommendations() {
        // The host merges recent installs and three promotional lists after loading the queue.
        hook("ui.DownloadListFragment$UpdateAdapterModelManager", "refreshAdapterRecommendData",
            List.class, new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam param) {
                    List<?> rows = (List<?>) param.args[0];
                    List<?> recent = new ArrayList<>(rows);
                    recent.removeIf(row -> !(PACKAGE + ".ui.applist.ModelWrapper$UnActiveApp").equals(row.getClass().getName()));
                    param.args[0] = recent;
                }
            });
    }

    private void updateRecommendations() {
        // V2 appends the server list to a separately built local list of updates.
        hook(UPDATE_V2, "onRefreshPageData",
            List.class, boolean.class, JSONObject.class, new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam param) {
                    param.args[0] = new ArrayList<>();
                }
            });
        // Show local results even if the separate recommendation request is still pending.
        hook(UPDATE_V2, "onUpdateAppsChanged", new XC_MethodHook() {
            @Override protected void afterHookedMethod(MethodHookParam param) {
                if (param.hasThrowable() || (int) XposedHelpers.callMethod(param.thisObject, "getDataListSize") <= 0) return;
                XposedHelpers.callMethod(XposedHelpers.callMethod(param.thisObject, "getEmptyLoadingView"), "loadSuccess");
                XposedHelpers.callMethod(param.thisObject, "setContentVisible");
                ((View) XposedHelpers.callMethod(param.thisObject, "getRecyclerView")).setVisibility(View.VISIBLE);
            }
        });
        // V1 stops the loading indicator inside loadRecommendList when this switch is off.
        hook("model.AdSwitch", "isUpdateListRecommendSupported", XC_MethodReplacement.returnConstant(false));
        hook("model.AdSwitch", "isUpdateGridRecommendSupported", XC_MethodReplacement.returnConstant(false));
        hook("model.AdSwitch", "isUpdateAppRelatedRecommendSupported", XC_MethodReplacement.returnConstant(false));
        hook("ui.UpdateListFragment", "reloadRecommendList", XC_MethodReplacement.returnConstant(null));
    }

    private void batchUpdates() {
        // Both upgrade layouts register the action panel and a bottom spacer with this controller.
        hook("ui.UpdateAllViewController", "setViewHideWhenNoUpdate", View.class, View.class, new XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam param) {
                if (param.args[0] instanceof View panel) {
                    panel.setVisibility(View.GONE);
                    param.setResult(null);
                }
            }
        });
        hook("ui.UpdateAllAppItem", "onFinishInflate", new XC_MethodHook() {
            @Override protected void afterHookedMethod(MethodHookParam param) {
                hideChild(param.thisObject, 0x7f0b0d0b); // update_all
            }
        });
        for (String name : List.of("MineUpdateView", "HomeAppsUpdateView")) {
            String owner = "business_ui.main.mine.view." + name;
            XC_MethodHook hideButton = new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam param) {
                    Object root = param.thisObject instanceof View ? param.thisObject
                        : XposedHelpers.getObjectField(param.thisObject, "this$0");
                    hideChild(root, 0x7f0b0d13); // update_button_layout, including the count badge
                }
            };
            hook(owner, "onFinishInflate", hideButton);
            hook(owner + "$progressUpdateCallback$1", "switchUpdateButtonState", boolean.class, hideButton);
            hook(owner + "$progressUpdateCallback$1", "updateProgress", float.class, hideButton);
        }
        hook("util.NotificationUtils$Builder", "addShowButtonAction",
            String.class, Intent.class, int.class, boolean.class, new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam param) {
                    if (isBulkUpdate(param.args[1])) param.setResult(param.thisObject);
                }
            });
        hook("util.NotificationUtils", "getNotificationCustomView",
            String.class, String.class, String.class, List.class, Intent.class, boolean.class, new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam param) {
                    if (isBulkUpdate(param.args[4])) param.args[5] = false;
                }
            });
    }

    private static boolean isBulkUpdate(Object action) {
        if (!(action instanceof Intent intent) || !intent.getBooleanExtra("onClickButton", false)) return false;
        String packages = intent.getStringExtra("updatePackageList");
        return packages != null && packages.contains(",");
    }

    private static void hideChild(Object root, int id) {
        View button = ((View) root).findViewById(id);
        if (button != null) button.setVisibility(View.GONE);
    }
}
