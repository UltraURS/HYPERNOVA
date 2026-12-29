// SPDX-License-Identifier: GPL-3.0-only
package io.github.hypernova.feature.market;

import io.github.hypernova.config.Feature;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;
import static org.junit.Assert.*;

public class MarketRulesTest {
    @Test public void mixedSearchSuggestionsRemoveOnlyAdsAndKeepCachedResponse() throws Exception {
        JSONArray source = new JSONArray("""
            [{"type":"nativeSearchTopAdNormalApp","data":{}},
             {"type":"searchSugApps","data":{"title":"结果","listApp":[
              {"name":"快手","ads":1},{"name":"UU远程","ads":0},{"name":"广告设计"}]}},
             {"type":"searchSugWords","data":{"query":"uu远程"}},
             {"type":"listApp","data":{"ads":1}}]
            """);
        String before = source.toString();
        JSONArray result = MarketRules.filterCards(source, true, false, false);
        assertEquals(before, source.toString());
        assertEquals(2, result.length());
        JSONObject data = result.getJSONObject(0).getJSONObject("data");
        assertEquals("结果", data.getString("title"));
        assertEquals(2, data.getJSONArray("listApp").length());
        assertEquals("UU远程", data.getJSONArray("listApp").getJSONObject(0).getString("name"));
        assertEquals("广告设计", data.getJSONArray("listApp").getJSONObject(1).getString("name"));
        assertSame(source.get(2), result.get(1));
    }

    @Test public void nestedAdOnlyGroupsLeaveNoEmptyCards() throws Exception {
        JSONArray cards = new JSONArray("""
            [{"type":"rankCategory","data":{"rankCategory":[{"listApp":[{"ads":"1"}]}]}},
             {"type":"searchTopAdApp"},{"type":"noResultFillAd"},{"type":"nativeFeaturedBannerList"},
             {"type":"unknown","data":{"list":[{"isAd":true},{"name":"普通应用"}]}},
             {"type":"nativeUpdateApps"},{"type":"updatePageIgnoreAndHistory"},{"type":"updatePageUpdateFold"}]
            """);
        JSONArray result = MarketRules.filterCards(cards, true, false, false);
        assertEquals(4, result.length());
        assertEquals(1, result.getJSONObject(0).getJSONObject("data").getJSONArray("list").length());
        assertEquals("updatePageUpdateFold", result.getJSONObject(3).getString("type"));
    }

    @Test public void searchGuideIsIndependentAndPreservesHistory() throws Exception {
        JSONArray source = new JSONArray("""
            [{"type":"searchHistory","data":{"list":[{"name":"游戏"}]}},
             {"type":"horizontalApps","data":{"title":"热搜软件"}},
             {"type":"searchTopAdApp"},{"type":"unknownNewPromo"}]
            """);
        assertEquals(4, MarketRules.filterCards(source, false, false, false).length());
        assertEquals(3, MarketRules.filterCards(source, true, false, false).length());
        for (boolean ads : List.of(true, false)) {
            JSONArray result = MarketRules.filterCards(source, ads, true, false);
            assertEquals(1, result.length());
            assertSame(source.get(0), result.get(0));
        }
    }

    @Test public void homeKeepsOrdinaryFeedAndRemovesSponsoredItems() throws Exception {
        JSONArray cards = new JSONArray("""
            [{"type":"nativeFeaturedBannerList"},
             {"type":"nativeFeaturedRecApps","data":{"listApp":[{"ads":1},{"name":"普通应用"}]}},
             {"type":"todayRecommend"},{"type":"recApps"}]
            """);
        JSONArray home = MarketRules.filterCards(cards, true, false, true);
        assertEquals(3, home.length());
        assertEquals("普通应用", home.getJSONObject(0).getJSONObject("data")
            .getJSONArray("listApp").getJSONObject(0).getString("name"));
        assertEquals(0, MarketRules.filterCards(cards, true, false, false).length());
        assertEquals(2, cards.getJSONObject(1).getJSONObject("data").getJSONArray("listApp").length());
    }

    @Test public void homeDoesNotBecomeBlankWhenEveryCardMatches() throws Exception {
        JSONArray cards = new JSONArray("""
            [{"type":"nativeFeaturedRecApps","data":{"ads":1}}]
            """);
        assertSame(cards, MarketRules.filterCards(cards, true, false, true));
    }

    @Test public void detailKeepsCommentsAndOriginalOrder() {
        List<String> tabs = List.of("detailTab", "commentTab", "native_market_recommend", "recommendTab");
        assertEquals(List.of("detailTab", "commentTab"), MarketRules.filterTabs(tabs, MarketRules::isFeatured));
        assertEquals(4, tabs.size());
    }

    @Test public void navigationSupportsTagsAndLocalTitlesAndHasFallback() {
        assertEquals(Feature.MARKET_HIDE_GAMES, MarketRules.navigationOption("native_market_game", ""));
        assertEquals(Feature.MARKET_HIDE_QUICK, MarketRules.navigationOption("native_market_quick_game", ""));
        assertEquals(Feature.MARKET_HIDE_MINE, MarketRules.navigationOption("mine", ""));
        assertEquals(Feature.MARKET_HIDE_HOME, MarketRules.navigationOption("index", ""));
        assertEquals(Feature.MARKET_HIDE_RANK, MarketRules.navigationOption("new_rank", "榜单"));
        assertNull(MarketRules.navigationOption("new", "新页面"));
        List<String> tabs = List.of("首页", "游戏", "榜单", "小游戏", "我的");
        assertEquals(List.of("首页", "我的"), MarketRules.filterTabs(tabs, x -> !x.equals("首页") && !x.equals("我的")));
        assertEquals(List.of("游戏"), MarketRules.filterTabs(List.of("游戏", "榜单"), x -> true));
        assertSame(tabs, MarketRules.filterTabs(tabs, x -> false));
    }
}
