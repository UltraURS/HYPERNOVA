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

    // Operate on the decoded component list, leaving the host's cached response untouched.
    static JSONArray filterCards(JSONArray cards, boolean ads, boolean guide, boolean home) throws JSONException {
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
                if (!home && RECOMMENDATIONS.contains(type)) continue;
                if (type.startsWith("nativeSearchTopAd") || PROMOTIONS.contains(type) || isAd(card)) continue;
                JSONObject data = card.optJSONObject("data");
                if (data != null) {
                    JSONObject clean = filterAds(data);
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

    private static JSONObject filterAds(JSONObject data) throws JSONException {
        if (isAd(data)) return null;
        JSONObject result = data;
        for (String key : List.of("listApp", "rankCategory", "list")) {
            JSONArray items = data.optJSONArray(key);
            if (items == null || items.length() == 0) continue;
            JSONArray kept = new JSONArray();
            boolean changed = false;
            for (int i = 0; i < items.length(); i++) {
                Object item = items.get(i);
                Object clean = item instanceof JSONObject child ? filterAds(child) : item;
                if (clean != item) changed = true;
                if (clean != null) kept.put(clean);
            }
            if (kept.length() == 0) return null;
            if (changed) {
                if (result == data) result = copy(data);
                result.put(key, kept);
            }
        }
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
