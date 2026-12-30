// SPDX-License-Identifier: GPL-3.0-only
package io.github.hypernova.feature.market;

import io.github.hypernova.config.Feature;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

final class MarketRules {
    private MarketRules() { }

    static Feature navigationOption(String tag, String title) {
        return switch (title) {
            case "首页" -> Feature.MARKET_HIDE_HOME;
            case "游戏" -> Feature.MARKET_HIDE_GAMES;
            case "榜单" -> Feature.MARKET_HIDE_RANK;
            case "小游戏" -> Feature.MARKET_HIDE_QUICK;
            case "我的" -> Feature.MARKET_HIDE_MINE;
            default -> switch (tag) {
                case "native_market_home", "index", "home" -> Feature.MARKET_HIDE_HOME;
                case "native_market_game", "game" -> Feature.MARKET_HIDE_GAMES;
                case "native_market_rank", "rank" -> Feature.MARKET_HIDE_RANK;
                case "native_market_quick_game", "quickGame" -> Feature.MARKET_HIDE_QUICK;
                case "native_market_mine", "mine" -> Feature.MARKET_HIDE_MINE;
                default -> null;
            };
        };
    }

    static boolean isFeatured(String tag) {
        return "native_market_recommend".equals(tag) || "recommendTab".equals(tag);
    }

    static <T> List<T> filterTabs(List<T> tabs, Predicate<T> hide) {
        List<T> kept = new ArrayList<>(tabs);
        kept.removeIf(hide);
        if (kept.size() == tabs.size() || tabs.isEmpty()) return tabs;
        // Server variants may supply only a subset of the five configured tabs.
        if (kept.isEmpty()) kept.add(tabs.get(0));
        return kept;
    }

    // These are ordinary sections on the home feed, even though other pages use them for cross-promotion.
    private static final Set<String> RECOMMENDATIONS = Set.of(
        "appAssembleRecommend", "appAssembleRecommendNet", "elderAppAssembleRecommend",
        "elderAppAssembleRecommendNet", "nativeFeaturedRecApps", "nativeGameRecApps",
        "nativeRecommendCollection", "nativeRichMediaRecommendBigIcon", "recommend",
        "recApp", "recApps", "recRichMedia", "cacheMoreRecApps", "todayRecommend"
    );

    private static final Set<String> PROMOTIONS = Set.of(
        "searchTopAdApp", "noResultFillAd", "searchBanner", "nativeMyPageCarouselBanner",
        "nativeFeaturedBannerList", "nativeFeaturedBitmapBanner", "topicBanner", "verticalBannerApps",
        "nativeFeaturedActivity", "nativeWelfareActivityList", "nativeEyeSuctionType",
        "unableDownloadRecApp", "miniCardRecApp", "hotSuggestion", "ceilingHotwords",
        "pinnedHotwords", "horizontalHotWords", "verticalHotWords"
    );

    private static boolean isSearchRecommendation(JSONObject data) {
        if (data == null) return false;
        String title = data.optString("title");
        if (title.isEmpty()) title = data.optString("linkTitle");
        if (title.indexOf('<') >= 0) title = title.replaceAll("<[^>]+>", "");
        title = title.trim();
        return title.startsWith("搜索") && title.endsWith("的人也在看");
    }

    static JSONArray removeSearchRecommendations(JSONArray cards) throws JSONException {
        JSONArray kept = new JSONArray();
        for (int i = 0; i < cards.length(); i++) {
            JSONObject card = cards.optJSONObject(i);
            if (card != null && isSearchRecommendation(card.optJSONObject("data"))) continue;
            kept.put(cards.get(i));
        }
        return kept.length() == cards.length() ? cards : kept;
    }

    // Operate on the decoded component list, leaving the host's cached response untouched.
    static JSONArray filterCards(JSONArray cards, boolean ads, boolean guide, boolean home, String query) throws JSONException {
        if (query != null) query = query.trim();
        JSONArray result = new JSONArray();
        for (int i = 0; i < cards.length(); i++) {
            JSONObject card = cards.optJSONObject(i);
            if (card == null) {
                result.put(cards.get(i));
                continue;
            }
            String type = card.optString("type");
            if (guide && !"searchHistory".equals(type)) continue;
            if (ads && !"searchHistory".equals(type)) {
                JSONObject data = card.optJSONObject("data");
                boolean recommendation = !home && RECOMMENDATIONS.contains(type)
                    && !(query != null && isSearchRecommendation(data));
                boolean blocked = recommendation || type.startsWith("nativeSearchTopAd")
                    || PROMOTIONS.contains(type) || isAd(card);
                if (blocked && (query == null || data == null)) continue;
                if (data != null) {
                    JSONObject clean = filterAds(data, query, blocked);
                    if (clean == null) continue;
                    if (clean != data) card = copy(card).put("data", clean);
                }
            }
            result.put(card);
        }
        // A server experiment can fill the entire home page with a single sponsored feed.
        return home && result.length() == 0 ? cards : result;
    }

    private static boolean isAd(JSONObject item) {
        return item.optInt("ads") == 1 || item.optBoolean("isAd") || item.optInt("isAd") == 1;
    }

    private static boolean keepSearchApp(JSONObject app, String query) {
        // BaseAppDataBean.isShowAdTag excludes adType 2 even when ads == 1.
        if (app.optInt("ads") == 1 && app.optInt("adType") == 2) return true;
        if (query.isEmpty()) return false;
        if (query.equalsIgnoreCase(app.optString("packageName"))) return true;
        String name = app.optString("displayName", app.optString("name")).trim();
        if (!name.regionMatches(true, 0, query, 0, query.length())) return false;
        return name.length() == query.length() || " -—·:：".indexOf(name.charAt(query.length())) >= 0;
    }

    private static JSONObject filterAds(JSONObject data, String query, boolean blocked) throws JSONException {
        blocked = blocked || isAd(data);
        if (blocked && query == null) return null;
        // Search can put the only copy of a matching app inside a promoted card.
        boolean hasResults = false;
        JSONObject result = data;
        for (String key : List.of("listApp", "rankCategory", "list")) {
            JSONArray items = data.optJSONArray(key);
            if (items == null || items.length() == 0) continue;
            JSONArray kept = new JSONArray();
            boolean changed = false;
            for (int i = 0; i < items.length(); i++) {
                Object item = items.get(i);
                Object clean = item;
                if (item instanceof JSONObject child) clean = filterAds(child, query, blocked);
                else if (blocked) clean = null;
                if (clean != item) changed = true;
                if (clean != null) kept.put(clean);
            }
            if (kept.length() == 0) return null;
            hasResults = true;
            if (changed) {
                if (result == data) result = copy(data);
                result.put(key, kept);
            }
        }
        if (blocked && !hasResults && !keepSearchApp(data, query)) return null;
        return result;
    }

    static JSONObject copy(JSONObject source) throws JSONException {
        JSONObject copy = new JSONObject();
        for (java.util.Iterator<String> keys = source.keys(); keys.hasNext();) {
            String key = keys.next();
            copy.put(key, source.get(key));
        }
        return copy;
    }
}
