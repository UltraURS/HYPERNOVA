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
        JSONArray result = MarketRules.filterCards(source, true, false, false, "uu远程");
        assertEquals(before, source.toString());
        assertEquals(2, result.length());
        JSONObject data = result.getJSONObject(0).getJSONObject("data");
        assertEquals("结果", data.getString("title"));
        assertEquals(2, data.getJSONArray("listApp").length());
        assertEquals("UU远程", data.getJSONArray("listApp").getJSONObject(0).getString("name"));
        assertEquals("广告设计", data.getJSONArray("listApp").getJSONObject(1).getString("name"));
        assertSame(source.get(2), result.get(1));
    }

    @Test public void searchRecommendationsRemoveWholeGroupOnly() throws Exception {
        JSONArray cards = new JSONArray("""
            [{"type":"listApp","data":{"listApp":[{"displayName":"小红书","brief":"搜索小红书的人也在看"}]}},
             {"type":"verticalApps","data":{"title":"搜索小红书的人也在看","listApp":[
              {"displayName":"WorkBuddy"},{"displayName":"小米商城"}]}},
             {"type":"listApp","data":{"title":"安装小红书的用户还喜欢"}},
             {"type":"listApp","data":{"title":"其他结果"}}]
            """);
        String before = cards.toString();
        JSONArray kept = MarketRules.removeSearchRecommendations(cards);
        assertEquals(3, kept.length());
        assertSame(cards.get(0), kept.get(0));
        assertSame(cards.get(2), kept.get(1));
        assertSame(cards.get(3), kept.get(2));
        assertEquals(before, cards.toString());
        assertSame(kept, MarketRules.removeSearchRecommendations(kept));
    }

    @Test public void searchRecommendationsAreIndependentOfAdFiltering() throws Exception {
        JSONArray cards = new JSONArray("""
            [{"type":"recApps","data":{"title":"搜索<font color='#ff6600'>微信</font>的人也在看",
              "listApp":[{"displayName":"普通应用"},{"displayName":"广告应用","ads":1}]}},
             {"type":"verticalApps","data":{"linkTitle":"搜索 微信 的人也在看"}},
             {"type":"listApp","data":{"listApp":[{"displayName":"微信","ads":1}]}}]
            """);
        JSONArray adsOnly = MarketRules.filterCards(cards, true, false, false, "微信");
        assertEquals(3, adsOnly.length());
        assertEquals(1, adsOnly.getJSONObject(0).getJSONObject("data").getJSONArray("listApp").length());
        JSONArray groupsOnly = MarketRules.removeSearchRecommendations(cards);
        assertEquals(1, groupsOnly.length());
        assertSame(cards.get(2), groupsOnly.get(0));
        assertSame(cards.get(2), MarketRules.filterCards(groupsOnly, true, false, false, "微信").get(0));
    }

    @Test public void searchKeepsUnlabelledTopResultButRemovesCompetingAd() throws Exception {
        JSONArray cards = new JSONArray("""
            [{"type":"nativeSearchTopAdNormalApp","data":{"listApp":[{"displayName":"快手","ads":1,"adType":1}]}},
             {"type":"nativeSearchTopAdRichMediaApp","data":{"listApp":[{"displayName":"小红书","ads":1,"adType":2}]}},
             {"type":"listApp","data":{"listApp":[{"displayName":"小米商城"}]}}]
            """);
        JSONArray result = MarketRules.filterCards(cards, true, false, false, "小红书");
        assertEquals(2, result.length());
        assertSame(cards.get(1), result.get(0));
        assertSame(cards.get(2), result.get(1));
    }

    @Test public void searchPreservesOnlyMatchingAppInMixedPromotedCard() throws Exception {
        JSONArray cards = new JSONArray("""
            [{"type":"searchTopAdApp","data":{"name":"UU远程","listApp":[
              {"displayName":"快手","ads":1},{"displayName":"UU远程-流畅可靠","ads":1},
              {"displayName":"UU远程助手","ads":1}]}},
             {"type":"searchSugApps","data":{"listApp":[
              {"displayName":"其他","ads":1},{"displayName":"普通应用","ads":0}]}}]
            """);
        String before = cards.toString();
        JSONArray result = MarketRules.filterCards(cards, true, false, false, " uu远程 ");
        assertEquals(2, result.length());
        JSONArray apps = result.getJSONObject(0).getJSONObject("data").getJSONArray("listApp");
        assertEquals(1, apps.length());
        assertEquals("UU远程-流畅可靠", apps.getJSONObject(0).getString("displayName"));
        assertEquals(1, result.getJSONObject(1).getJSONObject("data").getJSONArray("listApp").length());
        assertEquals(before, cards.toString());
    }

    @Test public void unlabelledSearchResultsStayVisibleWithoutExactNameMatch() throws Exception {
        JSONArray cards = new JSONArray("""
            [{"type":"listApp","data":{"listApp":[{"displayName":"小红书","ads":1,"adType":2}]}},
             {"type":"listApp","data":{"listApp":[{"displayName":"快手","ads":1,"adType":1}]}}]
            """);
        JSONArray result = MarketRules.filterCards(cards, true, false, false, "小红");
        assertEquals(1, result.length());
        assertSame(cards.get(0), result.get(0));
        assertEquals(0, MarketRules.filterCards(cards, true, false, false, null).length());
        assertEquals(2, MarketRules.filterCards(cards, false, false, false, "小红").length());
    }

    @Test public void packageNameProtectsOnlyExactSearchHitInRecommendation() throws Exception {
        JSONArray cards = new JSONArray("""
            [{"type":"recApps","data":{"listApp":[
              {"packageName":"com.example.app","ads":1},{"packageName":"com.example.app.lite","ads":1}]}}]
            """);
        JSONArray result = MarketRules.filterCards(cards, true, false, false, "com.example.app");
        JSONArray apps = result.getJSONObject(0).getJSONObject("data").getJSONArray("listApp");
        assertEquals(1, apps.length());
        assertEquals("com.example.app", apps.getJSONObject(0).getString("packageName"));
        assertEquals(0, MarketRules.filterCards(cards, true, false, false, "  ").length());
    }

    @Test public void nestedAdOnlyGroupsLeaveNoEmptyCards() throws Exception {
        JSONArray cards = new JSONArray("""
            [{"type":"rankCategory","data":{"rankCategory":[{"listApp":[{"ads":"1"}]}]}},
             {"type":"searchTopAdApp"},{"type":"noResultFillAd"},{"type":"nativeFeaturedBannerList"},
             {"type":"unknown","data":{"list":[{"isAd":true},{"name":"普通应用"}]}},
             {"type":"nativeUpdateApps"},{"type":"updatePageIgnoreAndHistory"},{"type":"updatePageUpdateFold"}]
            """);
        JSONArray result = MarketRules.filterCards(cards, true, false, false, null);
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
        assertEquals(4, MarketRules.filterCards(source, false, false, false, null).length());
        assertEquals(3, MarketRules.filterCards(source, true, false, false, null).length());
        for (boolean ads : List.of(true, false)) {
            JSONArray result = MarketRules.filterCards(source, ads, true, false, null);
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
        JSONArray home = MarketRules.filterCards(cards, true, false, true, null);
        assertEquals(3, home.length());
        assertEquals("普通应用", home.getJSONObject(0).getJSONObject("data")
            .getJSONArray("listApp").getJSONObject(0).getString("name"));
        assertEquals(0, MarketRules.filterCards(cards, true, false, false, null).length());
        assertEquals(2, cards.getJSONObject(1).getJSONObject("data").getJSONArray("listApp").length());
    }

    @Test public void homeDoesNotBecomeBlankWhenEveryCardMatches() throws Exception {
        JSONArray cards = new JSONArray("""
            [{"type":"nativeFeaturedRecApps","data":{"ads":1}}]
            """);
        assertSame(cards, MarketRules.filterCards(cards, true, false, true, null));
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
