package com.alfred.wearbridge.core.wifi

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WifiConfigStoreParserTest {

    @Test
    fun parsesAndroid14SecurityParamsAndFiltersUnsupportedNetworks() {
        val xml = """
            <?xml version='1.0' encoding='utf-8' standalone='yes' ?>
            <WifiConfigStoreData>
              <NetworkList>
                <Network>
                  <WifiConfiguration>
                    <string name="ConfigKey">&quot;Home5G&quot;SAE</string>
                    <string name="SSID">&quot;Home5G&quot;</string>
                    <string name="PreSharedKey">&quot;MySecret!Pass&quot;</string>
                    <boolean name="HiddenSSID" value="true" />
                    <boolean name="AutoJoinEnabled" value="true" />
                    <SecurityParamsList>
                      <SecurityParams>
                        <int name="SecurityType" value="2" />
                        <boolean name="IsEnabled" value="true" />
                      </SecurityParams>
                      <SecurityParams>
                        <int name="SecurityType" value="4" />
                        <boolean name="IsEnabled" value="true" />
                      </SecurityParams>
                    </SecurityParamsList>
                  </WifiConfiguration>
                </Network>
                <Network>
                  <WifiConfiguration>
                    <string name="SSID">&quot;CafeFree&quot;</string>
                    <boolean name="HiddenSSID" value="false" />
                    <SecurityParamsList>
                      <SecurityParams>
                        <int name="SecurityType" value="0" />
                        <boolean name="IsEnabled" value="true" />
                      </SecurityParams>
                    </SecurityParamsList>
                  </WifiConfiguration>
                </Network>
                <Network>
                  <WifiConfiguration>
                    <string name="SSID">&quot;CorpEAP&quot;</string>
                    <SecurityParamsList>
                      <SecurityParams>
                        <int name="SecurityType" value="3" />
                        <boolean name="IsEnabled" value="true" />
                      </SecurityParams>
                    </SecurityParamsList>
                  </WifiConfiguration>
                </Network>
                <Network>
                  <WifiConfiguration>
                    <string name="SSID">&quot;PasspointNet&quot;</string>
                    <string name="FQDN">isp.example.com</string>
                    <string name="PreSharedKey">&quot;ignored&quot;</string>
                    <SecurityParamsList>
                      <SecurityParams>
                        <int name="SecurityType" value="2" />
                      </SecurityParams>
                    </SecurityParamsList>
                  </WifiConfiguration>
                </Network>
                <Network>
                  <WifiConfiguration>
                    <string name="SSID">&quot;NoAutoJoin&quot;</string>
                    <string name="PreSharedKey">&quot;ignored&quot;</string>
                    <boolean name="AutoJoinEnabled" value="false" />
                    <SecurityParamsList>
                      <SecurityParams>
                        <int name="SecurityType" value="2" />
                      </SecurityParams>
                    </SecurityParamsList>
                  </WifiConfiguration>
                </Network>
                <Network>
                  <WifiConfiguration>
                    <string name="SSID">&quot;EphemeralNet&quot;</string>
                    <boolean name="Ephemeral" value="true" />
                    <SecurityParamsList>
                      <SecurityParams>
                        <int name="SecurityType" value="0" />
                      </SecurityParams>
                    </SecurityParamsList>
                  </WifiConfiguration>
                </Network>
              </NetworkList>
            </WifiConfigStoreData>
        """.trimIndent()

        val parsed = WifiConfigStoreParser.parse(xml)
        assertEquals(2, parsed.size)

        val home = parsed[0]
        assertEquals("Home5G", home.ssid)
        assertEquals(WifiSecurityType.SAE, home.securityType)
        assertTrue(home.hidden)
        // Security check: toString must NEVER leak the password.
        assertFalse(home.toString().contains("MySecret!Pass"))

        val cafe = parsed[1]
        assertEquals("CafeFree", cafe.ssid)
        assertEquals(WifiSecurityType.NONE, cafe.securityType)
        assertNull(cafe.password)
        assertFalse(cafe.hidden)

        val payload = WifiConfigPayloadBuilder.build(parsed)
        assertNotNull(payload)
        assertEquals(2, payload!!.networkCount)
        assertEquals(listOf("Home5G", "CafeFree"), payload.ssids)
        assertFalse(payload.toString().contains("MySecret!Pass"))
        assertEquals(
            """{"size":2,"wifiConfigs":[{"s":"\"Home5G\"","k":4,"p":"\"MySecret!Pass\"","h":true},{"s":"\"CafeFree\"","k":0}]}""",
            payload.json,
        )
    }

    @Test
    fun parsesLegacyAllowedKeyMgmtBitSetAndOweAndWepAndHexPsk() {
        val hexPsk = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"
        val xml = """
            <WifiConfigStoreData>
              <NetworkList>
                <Network>
                  <WifiConfiguration>
                    <string name="SSID">&quot;LegacyPSK&quot;</string>
                    <string name="PreSharedKey">$hexPsk</string>
                    <byte-array name="AllowedKeyMgmt" num="1">02</byte-array>
                  </WifiConfiguration>
                </Network>
                <Network>
                  <WifiConfiguration>
                    <string name="SSID">&quot;OweHotspot&quot;</string>
                    <byte-array name="AllowedKeyMgmt" num="2">0002</byte-array>
                  </WifiConfiguration>
                </Network>
                <Network>
                  <WifiConfiguration>
                    <string name="SSID">&quot;OldWep&quot;</string>
                    <byte-array name="AllowedKeyMgmt" num="1">01</byte-array>
                    <string-array name="WEPKeys" num="4">
                      <item value="&quot;12345&quot;" />
                      <item value="" />
                      <item value="" />
                      <item value="" />
                    </string-array>
                    <int name="WEPTxKeyIndex" value="0" />
                  </WifiConfiguration>
                </Network>
              </NetworkList>
            </WifiConfigStoreData>
        """.trimIndent()

        val parsed = WifiConfigStoreParser.parse(xml)
        assertEquals(3, parsed.size)
        assertEquals(WifiSecurityType.PSK, parsed[0].securityType)
        assertEquals(WifiSecurityType.OWE, parsed[1].securityType)
        assertEquals(WifiSecurityType.WEP, parsed[2].securityType)

        val payload = WifiConfigPayloadBuilder.build(parsed)!!
        assertEquals(3, payload.networkCount)
        assertTrue(payload.json.contains("\"p\":\"$hexPsk\""))
        assertTrue(payload.json.contains("{\"s\":\"\\\"OweHotspot\\\"\",\"k\":1}"))
        assertTrue(payload.json.contains("{\"s\":\"\\\"OldWep\\\"\",\"k\":2,\"p\":\"\\\"12345\\\"\"}"))
    }

    @Test
    fun malformedOrEmptyXmlReturnsEmptySafely() {
        assertTrue(WifiConfigStoreParser.parse("").isEmpty())
        assertTrue(WifiConfigStoreParser.parse("<broken><xml").isEmpty())
        assertNull(WifiConfigPayloadBuilder.build(emptyList()))
    }
}
