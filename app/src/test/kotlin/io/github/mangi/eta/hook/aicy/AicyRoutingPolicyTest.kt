package io.github.mangi.eta.hook.aicy

import io.github.mangi.eta.hook.aicy.AicyRouteDecision.ETA_AGENT
import io.github.mangi.eta.hook.aicy.AicyRouteDecision.LOCAL_SKILL
import org.junit.Assert.assertEquals
import org.junit.Test

class AicyRoutingPolicyTest {
    @Test
    fun `simple local system commands stay on Aicy native skills`() {
        assertEquals(LOCAL_SKILL, AicyRoutingPolicy.decide("CMD", null, "打开手电筒"))
        assertEquals(LOCAL_SKILL, AicyRoutingPolicy.decide("CMD", null, "关闭手电筒"))
        assertEquals(LOCAL_SKILL, AicyRoutingPolicy.decide("CMD", null, "帮我设个明早7点的闹钟"))
        assertEquals(LOCAL_SKILL, AicyRoutingPolicy.decide("CALENDAR", null, "设一个明天早上七点的闹钟"))
        assertEquals(LOCAL_SKILL, AicyRoutingPolicy.decide("TIMER", null, "倒计时五分钟"))
        assertEquals(LOCAL_SKILL, AicyRoutingPolicy.decide("TELEPHONE", null, "给妈妈打电话"))
        assertEquals(LOCAL_SKILL, AicyRoutingPolicy.decide("APP", null, "打开微信"))
        assertEquals(LOCAL_SKILL, AicyRoutingPolicy.decide("OPEN_ACTION", null, "微信扫一扫"))
    }

    @Test
    fun `open questions and web search intents always go to Eta Agent`() {
        assertEquals(ETA_AGENT, AicyRoutingPolicy.decide("SEARCH", "largemodel", "今天的天气为什么冷"))
        assertEquals(ETA_AGENT, AicyRoutingPolicy.decide("SEARCH", "search", "魅族20参数"))
        assertEquals(ETA_AGENT, AicyRoutingPolicy.decide("SEARCH", "search_va", "查一下某某新闻"))
        assertEquals(ETA_AGENT, AicyRoutingPolicy.decide("CHAT", "chat", "给我讲个故事"))
        assertEquals(ETA_AGENT, AicyRoutingPolicy.decide("BAIKE", "baike", "什么是量子计算"))
        assertEquals(ETA_AGENT, AicyRoutingPolicy.decide("WEATHER", null, "明天天气怎么样"))
    }

    @Test
    fun `complex multi-step instructions bypass local whitelist`() {
        assertEquals(ETA_AGENT, AicyRoutingPolicy.decide("APP", null, "打开微信然后给文件传输助手发条消息"))
        assertEquals(ETA_AGENT, AicyRoutingPolicy.decide("CMD", null, "打开蓝牙顺便把音量调到最大"))
        assertEquals(ETA_AGENT, AicyRoutingPolicy.decide("CALENDAR", null, "创建一个非常详细的项目复盘会议日程并且把会议主题和大纲整理成一份不少于两百字的摘要发给我"))
    }
}
