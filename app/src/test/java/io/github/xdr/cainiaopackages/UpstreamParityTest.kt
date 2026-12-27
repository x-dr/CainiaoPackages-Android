package io.github.xdr.cainiaopackages

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.EOFException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.util.Calendar
import java.util.TimeZone
import javax.net.ssl.SSLException
import javax.net.ssl.SSLHandshakeException

class UpstreamParityTest {
    private fun shanghaiMillis(year: Int, month: Int, day: Int, hour: Int = 12, minute: Int = 0): Long {
        val cal = Calendar.getInstance(TimeZone.getTimeZone("Asia/Shanghai")).apply {
            set(year, month - 1, day, hour, minute, 0)
            set(Calendar.MILLISECOND, 0)
        }
        return cal.timeInMillis
    }

    @Test
    fun pastedCookieParserSupportsAllPddFormats() {
        val fakeToken = "FAKEPDDTOKEN1234567890ABCDEF"
        val fakeUid = "90001234"

        // 1. Standard Cookie header
        val fromHeader = PastedCookieParser.parsePDD("Cookie: PDDAccessToken=$fakeToken; pdd_user_id=$fakeUid; api_uid=FAKEAPIUID01")
        assertEquals(fakeToken, fromHeader.firstOrNull { it.name == "PDDAccessToken" }?.value)
        assertEquals(fakeUid, fromHeader.firstOrNull { it.name == "pdd_user_id" }?.value)

        // 2. document.cookie assignment
        val fromDoc = PastedCookieParser.parsePDD("""document.cookie = "PDDAccessToken=$fakeToken; pdd_user_id=$fakeUid"""")
        assertEquals(fakeToken, fromDoc.firstOrNull { it.name == "PDDAccessToken" }?.value)

        // 3. Full HTTP request with AccessToken header & pdduid query param
        val rawHttp = """
            GET /proxy/api/api/aristotle/order_list_v4?pdduid=$fakeUid HTTP/1.1
            Host: mobile.yangkeduo.com
            AccessToken: $fakeToken
            User-Agent: TestAgent
        """.trimIndent()
        val fromHttp = PastedCookieParser.parsePDD(rawHttp)
        assertEquals(fakeToken, fromHttp.firstOrNull { it.name == "PDDAccessToken" }?.value)
        assertEquals(fakeUid, fromHttp.firstOrNull { it.name == "pdd_user_id" }?.value)

        // 4. Set-Cookie with domain filtering
        val setCookie = """
            Set-Cookie: PDDAccessToken=$fakeToken; Domain=.yangkeduo.com; Path=/; HttpOnly; Secure
            Set-Cookie: other_site=IGNORED; Domain=.example.com; Path=/
        """.trimIndent()
        val fromSetCookie = PastedCookieParser.parsePDD(setCookie)
        assertEquals(fakeToken, fromSetCookie.firstOrNull { it.name == "PDDAccessToken" }?.value)
        assertNull(fromSetCookie.firstOrNull { it.name == "other_site" })

        // 5. Cookie-Editor JSON array
        val jsonArray = """[
            {"name":"PDDAccessToken","value":"$fakeToken","domain":".yangkeduo.com"},
            {"name":"pdd_user_id","value":"$fakeUid","domain":".pinduoduo.com"},
            {"name":"blocked","value":"NOPE","domain":".unrelated.example"}
        ]"""
        val fromJsonArr = PastedCookieParser.parsePDD(jsonArray)
        assertEquals(fakeToken, fromJsonArr.firstOrNull { it.name == "PDDAccessToken" }?.value)
        assertEquals(fakeUid, fromJsonArr.firstOrNull { it.name == "pdd_user_id" }?.value)
        assertNull(fromJsonArr.firstOrNull { it.name == "blocked" })

        // 6. JSON object with nested headers
        val jsonObj = """{"headers":{"AccessToken":"$fakeToken","Cookie":"pdd_user_id=$fakeUid"}}"""
        val fromJsonObj = PastedCookieParser.parsePDD(jsonObj)
        assertEquals(fakeToken, fromJsonObj.firstOrNull { it.name == "PDDAccessToken" }?.value)
        assertEquals(fakeUid, fromJsonObj.firstOrNull { it.name == "pdd_user_id" }?.value)

        // 7. Multiline cURL with -H and -b
        val curl = """
            curl 'https://mobile.yangkeduo.com/proxy/api/api/aristotle/order_list_v4?pdduid=$fakeUid' \
              -H 'AccessToken: $fakeToken' \
              -b 'api_uid=FAKEUID99'
        """.trimIndent()
        val fromCurl = PastedCookieParser.parsePDD(curl)
        assertEquals(fakeToken, fromCurl.firstOrNull { it.name == "PDDAccessToken" }?.value)
        assertEquals(fakeUid, fromCurl.firstOrNull { it.name == "pdd_user_id" }?.value)
        assertEquals("FAKEUID99", fromCurl.firstOrNull { it.name == "api_uid" }?.value)

        // 8. Netscape format with #HttpOnly_
        val netscape = "#HttpOnly_.yangkeduo.com\tTRUE\t/\tTRUE\t1999999999\tPDDAccessToken\t$fakeToken"
        val fromNetscape = PastedCookieParser.parsePDD(netscape)
        assertEquals(fakeToken, fromNetscape.firstOrNull { it.name == "PDDAccessToken" }?.value)

        // 9. DevTools TSV table
        val tsv = "Name\tValue\tDomain\nPDDAccessToken\t$fakeToken\t.yangkeduo.com\npdd_user_id\t$fakeUid\t.yangkeduo.com"
        val fromTsv = PastedCookieParser.parsePDD(tsv)
        assertEquals(fakeToken, fromTsv.firstOrNull { it.name == "PDDAccessToken" }?.value)
        assertEquals(fakeUid, fromTsv.firstOrNull { it.name == "pdd_user_id" }?.value)

        // 10. Percent-encoded Cookie string
        val encoded = "PDDAccessToken%3D$fakeToken%3B%20pdd_user_id%3D$fakeUid"
        val fromEncoded = PastedCookieParser.parsePDD(encoded)
        assertEquals(fakeToken, fromEncoded.firstOrNull { it.name == "PDDAccessToken" }?.value)

        // 11. Bare token value
        val fromBare = PastedCookieParser.parsePDD(fakeToken)
        assertEquals(fakeToken, fromBare.firstOrNull { it.name == "PDDAccessToken" }?.value)
    }

    @Test
    fun pastedCookieValidationDiagnostics() {
        val valid = PastedCookieParser.validatePddImport("PDDAccessToken=FAKEVALIDTOKEN1234567890; pdd_user_id=123456")
        assertTrue(valid.any { it.name == "PDDAccessToken" && it.domain == ".yangkeduo.com" })

        // Missing token with other cookies (e.g. document.cookie) explains HttpOnly reason
        val errHttpOnly = runCatching {
            PastedCookieParser.validatePddImport("api_uid=FAKE123; _nano_fp=FAKE456")
        }.exceptionOrNull()
        assertTrue(errHttpOnly is ApiFailure)
        assertTrue(errHttpOnly?.message.orEmpty().contains("HttpOnly"))
        assertTrue(errHttpOnly?.message.orEmpty().contains("api_uid"))

        // Totally invalid input gives format hint
        val errEmpty = runCatching { PastedCookieParser.validatePddImport("hello world") }.exceptionOrNull()
        assertTrue(errEmpty is ApiFailure)
        assertTrue(errEmpty?.message.orEmpty().contains("PDDAccessToken"))
    }

    @Test
    fun pddCookieHeaderMergesDualDomainsWithYangkeduoPriority() {
        val cookies = listOf(
            StoredCookie("PDDAccessToken", "FROM_PDD", ".pinduoduo.com"),
            StoredCookie("PDDAccessToken", "FROM_YKD", ".yangkeduo.com"),
            StoredCookie("pdd_user_id", "88888", ".pinduoduo.com"),
            StoredCookie("other", "IGNORED", ".example.com")
        )
        val header = CookieJarUtil.pddCookieHeader(cookies)
        assertTrue(header.contains("PDDAccessToken=FROM_YKD"))
        assertTrue(header.contains("pdd_user_id=88888"))
        assertFalse(header.contains("IGNORED"))
    }

    @Test
    fun normalizeTimeHandlesRelativeAndCrossYearDates() {
        val janNow = java.time.Instant.ofEpochMilli(shanghaiMillis(2026, 1, 5, 10, 30))
        assertEquals("2026-01-05 08:15:00", CarrierParser.normalizeTime("今天 08:15", janNow))
        assertEquals("2026-01-04 21:00:00", CarrierParser.normalizeTime("昨天 21:00", janNow))
        assertEquals("2026-01-03 09:05:00", CarrierParser.normalizeTime("前天 9:05", janNow))
        // Cross-year: Dec 29 when now is Jan 5 belongs to previous year (2025)
        assertEquals("2025-12-29 14:20:00", CarrierParser.normalizeTime("12-29 14:20", janNow))
        assertEquals("2026-01-02 18:00:00", CarrierParser.normalizeTime("01-02 18:00", janNow))
        assertEquals("2026-01-02 18:00:00", CarrierParser.normalizeTime("2026/1/2 18:00:00", janNow))
        assertEquals("2026-03-14 07:08:00", CarrierParser.normalizeTime("2026年3月14日 7:08", janNow))
        assertEquals("2026-01-05 10:30:00", CarrierParser.normalizeTime(janNow.toEpochMilli().toString(), janNow))
    }

    @Test
    fun parcelParserSeparatesLogoAndParsesCoordinatesAndHiddenCode() {
        val raw = JSONObject("""{
            "mailNo": "YT0000000000001",
            "partnerName": "圆通速递",
            "partnerLogoUrl": "https://img.alicdn.com/logo.png",
            "logisticsStatusDesc": "待取件",
            "logisticsStatus": "ARRIVED",
            "showPickupCode": false,
            "deliveryDate": "2026-06-02 18:00",
            "packageItem": [{"itemTitle": "测试书本"}],
            "packageStation": {
                "stationName": "示例驿站",
                "authCode": "needSms",
                "stationPackage": true,
                "stationLat": "3123041",
                "stationLng": "12147370"
            },
            "guoguoBizPackInfoList": [{
                "feature": {
                    "mailNo": "YT0000000000001",
                    "latitude": "31.230416",
                    "longitude": "121.473701"
                }
            }]
        }""")
        val parcel = ParcelParser.parse(raw)!!
        assertEquals("", parcel.image)
        assertEquals("https://img.alicdn.com/logo.png", parcel.logoUrl)
        assertEquals("", parcel.pickup)
        assertTrue(parcel.codeHidden)
        assertTrue(parcel.arrived)
        assertEquals("31.230416,121.473701", parcel.coordinate)
        assertEquals("31.23041,121.4737", parcel.stationCoordinate)
        assertEquals("2026-06-02 18:00", parcel.eta)
    }

    @Test
    fun pickupTextAndJdOrdersAndStoreParserParity() {
        assertTrue(PickupText.waiting("快件已投递至小区快递柜"))

        val jdOrderJson = JSONObject("""{
            "orderList": [{
                "orderId": "100200300",
                "orderStatusInfo": {"orderStatusName": "已评价"},
                "dataSubmit": "2026-05-01 12:00:00",
                "progressInfo": {"content": "您的订单已完成", "tip": "05-03 09:30"},
                "wareInfoList": [{"wname": "测试耳机", "imageurl": "https://img10.360buyimg.com/test.jpg"}]
            }]
        }""")
        val rows = JdOrders.page(jdOrderJson)
        assertEquals(1, rows.size)
        val parsedJd = JdOrders.order(rows[0])!!
        assertTrue(parsedJd.signed)
        assertEquals(JdExpress.LOGO_URL, parsedJd.logoUrl)

        val form = JdOrderCall.LIST.form(JSONObject().put("page", "1"), visitor = "VISITOR123")
        val names = (0 until form.size).associate { form.name(it) to form.value(it) }
        assertEquals("VISITOR123", names["openudid"])
        assertEquals("VISITOR123", names["uuid"])
        assertEquals("16.2.50", names["clientVersion"])
        assertEquals("Asia/Shanghai", names["xAPITz"])
        assertEquals("0_0_0_0", names["area"])

        // StoreParser.page unwraps __NEXT_DATA__ initialState and find prefers non-empty orders array
        val nextHtml = """<html><script id="__NEXT_DATA__" type="application/json">
            {"props":{"pageProps":{"initialState":{"emptyWrap":{"orders":[]},"data":{"orders":[
                {"order_sn":"260101-111222","order_status_prompt":"待收货","tracking_number":"JT0000001",
                 "order_goods":[{"goods_name":"测试商品"}],"order_time":1767580800}
            ]}}}}}
        </script></html>"""
        val page = StoreParser.page(nextHtml)!!
        val pddRows = StoreParser.orders(Channel.PDD, page)
        assertEquals(1, pddRows.size)
        val pddParcel = StoreParser.order(Channel.PDD, pddRows[0])!!
        assertEquals("JT0000001", pddParcel.mailNo)
        assertEquals("测试商品", pddParcel.title)
    }

    @Test
    fun miSsoAndHwCsrfAndJdVisitorHelpers() = runBlocking {
        // 1. Xiaomi SSO valid renewal across mi.com -> account.xiaomi.com -> m.mi.com callback
        val miCookies = StoredCookieSource(
            WebSite.MI,
            listOf(
                StoredCookie("passToken", "FAKE_PASS_TOKEN", ".account.xiaomi.com"),
                StoredCookie("serviceToken", "OLD_SVC", ".m.mi.com")
            )
        )
        val renewed = ChannelProtocolHelpers.renewMiSso(miCookies) { url, _ ->
            when {
                url.host == "m.mi.com" && url.encodedPath.contains("sso_callback") -> ProtocolHop(
                    302,
                    "https://m.mi.com/order/list",
                    listOf("serviceToken=NEW_SVC_TOKEN; Domain=.m.mi.com; Path=/; Secure")
                )
                url.host == "m.mi.com" -> ProtocolHop(302, "https://account.xiaomi.com/pass/serviceLoginAuth", emptyList())
                url.host == "account.xiaomi.com" -> ProtocolHop(302, "https://m.mi.com/v1/authorize/sso_callback?ticket=FAKE", emptyList())
                else -> ProtocolHop(200, "", emptyList())
            }
        }
        assertTrue(renewed)
        assertEquals("NEW_SVC_TOKEN", miCookies.cookieValue("serviceToken", "m.mi.com"))

        // 2. Xiaomi SSO rejects untrusted redirect domain
        val miBlocked = StoredCookieSource(
            WebSite.MI,
            listOf(StoredCookie("passToken", "FAKE_PASS_TOKEN", ".account.xiaomi.com"))
        )
        var hops = 0
        val rejected = ChannelProtocolHelpers.renewMiSso(miBlocked) { _, _ ->
            hops++
            ProtocolHop(302, "https://untrusted.example.com/steal", emptyList())
        }
        assertFalse(rejected)
        assertEquals(1, hops)
        assertFalse(ChannelProtocolHelpers.isAllowedMiSsoUrl("https://untrusted.example.com/x".toHttpUrl()))
        assertTrue(ChannelProtocolHelpers.isAllowedMiSsoUrl("https://account.xiaomi.com/pass".toHttpUrl()))

        // 3. Huawei CSRF extraction & refresh
        assertEquals("ABC123XYZ", ChannelProtocolHelpers.extractHwCsrf("""var csrftoken = "ABC123XYZ";"""))
        val hwCookies = StoredCookieSource(WebSite.HW, emptyList())
        val csrf = ChannelProtocolHelpers.refreshHwCsrf(hwCookies) { _, _ ->
            ProtocolHop(200, "", emptyList(), """window.csrftoken="HWCSRF987654";""")
        }
        assertEquals("HWCSRF987654", csrf)
        assertEquals("HWCSRF987654", hwCookies.cookieValue("CSRF-TOKEN", "openapi.vmall.com"))

        // 4. JD visitor extraction from __jda
        assertEquals("1700001234", ChannelProtocolHelpers.extractJdVisitor("122270672.1700001234.1700000000.1.2.3"))
        assertEquals("unknown", ChannelProtocolHelpers.extractJdVisitor(""))
    }

    @Test
    fun readPolicyNeverRetriesTlsOrAuthOrCancellation() {
        assertTrue(ReadPolicy.retryableHttp(502))
        assertTrue(ReadPolicy.retryableHttp(503))
        assertTrue(ReadPolicy.retryableHttp(504))
        assertFalse(ReadPolicy.retryableHttp(200))
        assertFalse(ReadPolicy.retryableHttp(401))
        assertFalse(ReadPolicy.retryableHttp(403))
        assertFalse(ReadPolicy.retryableHttp(429))
        assertFalse(ReadPolicy.retryableHttp(500))

        assertTrue(ReadPolicy.retryableError(SocketTimeoutException("timeout")))
        assertTrue(ReadPolicy.retryableError(ConnectException("refused")))
        assertTrue(ReadPolicy.retryableError(EOFException("eof")))
        assertFalse(ReadPolicy.retryableError(SSLException("tls fail")))
        assertFalse(ReadPolicy.retryableError(SSLHandshakeException("cert mismatch")))
        assertFalse(ReadPolicy.retryableError(CancellationException("cancelled")))
    }

    @Test
    fun routingAndManualMetadataPreservation() {
        // SF waybill in JD order prioritizes SF before JD when both active
        val route = AccountPolicy.traceChannels(
            no = "SF1234567890123",
            orderId = "jd:998877",
            preferred = setOf(Channel.JD),
            active = setOf(Channel.SF, Channel.JD)
        )
        assertEquals(listOf(Channel.SF, Channel.JD), route)

        // YTO public detail fallback allowed for non-JD YT when YTO not logged in, blocked for JD
        assertTrue(AccountPolicy.allowPublicYtoDetail("YT1234567890", setOf(Channel.TAOBAO), setOf(Channel.TAOBAO)))
        assertFalse(AccountPolicy.allowPublicYtoDetail("YT1234567890", setOf(Channel.JD), setOf(Channel.JD)))
        assertFalse(AccountPolicy.allowPublicYtoDetail("YT1234567890", setOf(Channel.YTO), setOf(Channel.YTO)))

        // Manual refresh preserves company and status when live trace omits them
        val oldTrace = Trace(company = "顺丰速运", status = "运输中", nodes = listOf(TraceNode("2026-01-01", "old")))
        val liveTrace = Trace(company = "", status = "", nodes = listOf(TraceNode("2026-01-02", "new")))
        val merged = ParcelRepository.mergeManualMetadata(liveTrace, known = null, previous = oldTrace)
        assertEquals("顺丰速运", merged.company)
        assertEquals("运输中", merged.status)
        assertEquals("new", merged.nodes.first().text)
    }

    @Test
    fun parcelFormattingHelpers() {
        assertEquals("05-12 09:30", ParcelFormatting.shortTimestamp("2026-05-12 09:30:45"))
        assertEquals("05-12 09:30", ParcelFormatting.shortTimestamp("05-12 09:30"))
        assertEquals("", ParcelFormatting.shortTimestamp("   "))

        val now = 1_767_580_800_000L
        assertEquals("刚刚", ParcelFormatting.relativeTime(now - 30_000L, now))
        assertEquals("5 分钟前", ParcelFormatting.relativeTime(now - 5 * 60_000L, now))
        assertEquals("3 小时前", ParcelFormatting.relativeTime(now - 3 * 3_600_000L, now))
        assertEquals("2 天前", ParcelFormatting.relativeTime(now - 2 * 86_400_000L, now))

        assertEquals("tel:13800138000", ParcelFormatting.telUri("138-0013-8000".replace("-", "")))
        assertEquals("tel:138-0013-8000", ParcelFormatting.telUri("138-0013-8000"))
        assertNull(ParcelFormatting.telUri("123"))

        assertEquals("geo:31.230416,121.473701?q=31.230416,121.473701", ParcelFormatting.geoUri("31.230416,121.473701"))
        assertNull(ParcelFormatting.geoUri("0,0"))
        assertNull(ParcelFormatting.geoUri("invalid"))

        assertEquals("上海" to "北京", ParcelFormatting.routeEndpoints("上海 → 北京"))
        assertNull(ParcelFormatting.routeEndpoints("单地名"))
    }
}
