package com.myintplus.core

import com.google.gson.JsonParser
import com.myintplus.AppConfig
import com.myintplus.dto.V2rayConfig
import com.myintplus.dto.entities.RulesetItem
import com.myintplus.util.JsonUtil
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class HotspotConfigRulesTest {

    @Test
    fun `applyProxySockoptSettings configures UseIPv4 tcpNoDelay keepAliveInterval 30 and optional tcpFastOpen`() {
        val outbound = V2rayConfig.OutboundBean(
            tag = AppConfig.TAG_PROXY,
            protocol = "vless",
            streamSettings = V2rayConfig.OutboundBean.StreamSettingsBean(),
        )

        CoreOutboundBuilder.applyProxySockoptSettings(
            outbound = outbound,
            ipv6Enabled = false,
            tcpFastOpen = true,
        )

        val sockopt = outbound.streamSettings?.sockopt
        assertEquals("UseIPv4", sockopt?.domainStrategy)
        assertEquals(true, sockopt?.TcpNoDelay)
        assertEquals(30, sockopt?.tcpKeepAliveInterval)
        assertEquals(true, sockopt?.tcpFastOpen)

        val json = JsonParser.parseString(JsonUtil.toJson(sockopt)).asJsonObject
        assertTrue(json.get("tcpNoDelay").asBoolean)
        assertEquals(30, json.get("tcpKeepAliveInterval").asInt)
        assertTrue(json.get("tcpFastOpen").asBoolean)
        assertEquals("UseIPv4", json.get("domainStrategy").asString)

        CoreOutboundBuilder.applyProxySockoptSettings(
            outbound = outbound,
            ipv6Enabled = true,
            tcpFastOpen = false,
        )
        assertEquals("UseIP", outbound.streamSettings?.sockopt?.domainStrategy)
        assertNull(outbound.streamSettings?.sockopt?.tcpFastOpen)
    }

    @Test
    fun `sanitizeRemoteDnsList enforces clean Cloudflare and Google DoH and strips Chinese DNS`() {
        val cleaned = CoreConfigManager.sanitizeRemoteDnsList(
            listOf("223.5.5.5", "https://dns.alidns.com/dns-query", "119.29.29.29")
        )
        assertEquals(
            listOf("https://1.1.1.1/dns-query", "https://8.8.8.8/dns-query"),
            cleaned,
        )
    }

    @Test
    fun `isChineseRoutingRule detects geoip cn and geosite cn rules`() {
        assertTrue(CoreConfigManager.isChineseRoutingRule(RulesetItem(ip = listOf("geoip:cn"), outboundTag = "direct")))
        assertTrue(CoreConfigManager.isChineseRoutingRule(RulesetItem(domain = listOf("geosite:cn"), outboundTag = "direct")))
        assertTrue(CoreConfigManager.isChineseRoutingRule(RulesetItem(domain = listOf("geosite:geolocation-!cn@cn"), outboundTag = "direct")))
        assertFalse(CoreConfigManager.isChineseRoutingRule(RulesetItem(ip = listOf("geoip:private"), outboundTag = "direct")))
        assertFalse(CoreConfigManager.isChineseRoutingRule(RulesetItem(network = "tcp,udp", outboundTag = "proxy")))
    }

    @Test
    fun `ensureBottomProxyCatchAllRule moves catch-all rule to the bottom as tcp,udp to proxy`() {
        val config = V2rayConfig(
            log = V2rayConfig.LogBean(),
            inbounds = ArrayList(),
            outbounds = ArrayList(),
            routing = V2rayConfig.RoutingBean(
                domainStrategy = "AsIs",
                rules = arrayListOf(
                    V2rayConfig.RoutingBean.RulesBean(port = "0-65535", outboundTag = AppConfig.TAG_PROXY),
                    V2rayConfig.RoutingBean.RulesBean(inboundTag = arrayListOf("dns"), outboundTag = AppConfig.TAG_PROXY),
                ),
            ),
        )

        CoreConfigManager.ensureBottomProxyCatchAllRule(config)

        assertEquals(2, config.routing.rules.size)
        assertEquals(listOf("dns"), config.routing.rules[0].inboundTag)
        val last = config.routing.rules.last()
        assertEquals("field", last.type)
        assertEquals("tcp,udp", last.network)
        assertEquals(AppConfig.TAG_PROXY, last.outboundTag)
        assertNull(last.port)
    }

    @Test
    fun `ensureLanDirectRouting inserts private CIDR direct rule after dns-out when allowLan is true`() {
        val config = V2rayConfig(
            log = V2rayConfig.LogBean(),
            inbounds = ArrayList(),
            outbounds = ArrayList(),
            routing = V2rayConfig.RoutingBean(
                domainStrategy = "AsIs",
                rules = arrayListOf(
                    V2rayConfig.RoutingBean.RulesBean(
                        inboundTag = arrayListOf("socks"),
                        outboundTag = "dns-out",
                        port = "53",
                    ),
                    V2rayConfig.RoutingBean.RulesBean(
                        network = "tcp,udp",
                        outboundTag = AppConfig.TAG_PROXY,
                    ),
                ),
            ),
        )

        CoreConfigManager.ensureLanDirectRouting(config, allowLan = true)

        assertEquals(3, config.routing.rules.size)
        assertEquals("dns-out", config.routing.rules[0].outboundTag)
        val lanRule = config.routing.rules[1]
        assertEquals(AppConfig.TAG_DIRECT, lanRule.outboundTag)
        assertEquals(listOf("192.168.0.0/16", "10.0.0.0/8", "172.16.0.0/12"), lanRule.ip)
        assertEquals(AppConfig.TAG_PROXY, config.routing.rules[2].outboundTag)
    }

    @Test
    fun `ensureLanDirectRouting does not modify rules when allowLan is false`() {
        val config = V2rayConfig(
            log = V2rayConfig.LogBean(),
            inbounds = ArrayList(),
            outbounds = ArrayList(),
            routing = V2rayConfig.RoutingBean(
                domainStrategy = "AsIs",
                rules = arrayListOf(
                    V2rayConfig.RoutingBean.RulesBean(network = "tcp,udp", outboundTag = AppConfig.TAG_PROXY),
                ),
            ),
        )

        CoreConfigManager.ensureLanDirectRouting(config, allowLan = false)

        assertEquals(1, config.routing.rules.size)
        assertEquals(AppConfig.TAG_PROXY, config.routing.rules[0].outboundTag)
    }

    @Test
    fun `ensureTrafficStatsEnabled hardens level 0 and level 8 policy timeouts for uninterrupted SOCKS5`() {
        val config = V2rayConfig(
            log = V2rayConfig.LogBean(),
            inbounds = ArrayList(),
            outbounds = ArrayList(),
            routing = V2rayConfig.RoutingBean(domainStrategy = "AsIs", rules = ArrayList()),
        )

        CoreConfigManager.ensureTrafficStatsEnabled(config)

        val level8 = config.policy?.levels?.get("8")
        val level0 = config.policy?.levels?.get("0")
        assertEquals(8, level8?.handshake)
        assertEquals(600, level8?.connIdle)
        assertEquals(5, level8?.uplinkOnly)
        assertEquals(10, level8?.downlinkOnly)
        assertEquals(8, level0?.handshake)
        assertEquals(600, level0?.connIdle)
        assertEquals(5, level0?.uplinkOnly)
        assertEquals(10, level0?.downlinkOnly)
    }
}
