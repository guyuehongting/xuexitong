package com.example.homeworkreminder.net

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * 内联合成页面，字段与超星个人中心一致；不含真实账号、学校或作业内容。
 * 只测纯函数 [parseAccountProfile]，不触网。
 */
class AccountProfileTest {
    private val baseWithNameAndSchool = """
        <html><head><title>个人中心</title></head><body>
        <div class="ucenter" aria-label="账号：张三">张三</div>
        <span id="siteName" title="示例大学">示例大学</span>
        </body></html>
    """.trimIndent()

    private val manageWithMaskedPhone = """
        <html><body>
        <p>手机号：138****8000</p>
        <p>学号：202112345</p>
        </body></html>
    """.trimIndent()

    @Test fun readsNameAndSchoolFromBasePageOnly() {
        val profile = parseAccountProfile(baseWithNameAndSchool, null)
        assertEquals("张三", profile?.name)
        assertEquals("示例大学", profile?.school)
        assertNull(profile?.phone)
    }

    @Test fun readsMaskedPhoneFromAccountManageOnly() {
        val profile = parseAccountProfile(null, manageWithMaskedPhone)
        assertEquals("138****8000", profile?.phone)
        assertNull(profile?.name)
        assertNull(profile?.school)
    }

    @Test fun combinesBothPages() {
        val profile = parseAccountProfile(baseWithNameAndSchool, manageWithMaskedPhone)
        assertEquals("张三", profile?.name)
        assertEquals("示例大学", profile?.school)
        assertEquals("138****8000", profile?.phone)
    }

    @Test fun toleratesHalfwidthColonAndWhitespace() {
        val base = "<div aria-label=\"账号: 李四 \">李四</div>"
        assertEquals("李四", parseAccountProfile(base, null)?.name)
    }

    @Test fun prefersPlainPhoneWhenPresent() {
        val manage = "<html><body><p>手机 13812348000</p></body></html>"
        assertEquals("13812348000", parseAccountProfile(null, manage)?.phone)
    }

    @Test fun fallsBackToBasePageForPhone() {
        val base = baseWithNameAndSchool + "<p>绑定手机 13912340000</p>"
        assertEquals("13912340000", parseAccountProfile(base, null)?.phone)
    }

    @Test fun returnsNullWhenBothPagesEmptyOrNull() {
        assertNull(parseAccountProfile(null, null))
        assertNull(parseAccountProfile("<html></html>", "<html></html>"))
    }

    @Test fun doesNotMistakeStudentIdIdCardOrTimestampForPhone() {
        val manage = """
            <html><body>
            <p>学号：202112345678</p>
            <p>身份证：110101199003071234</p>
            <p>更新时间：1700000000000</p>
            </body></html>
        """.trimIndent()
        assertNull(parseAccountProfile(null, manage))
    }

    @Test fun handlesLineBreaksAroundFields() {
        val base = "<div\n class=\"x\"\n aria-label=\"账号：\n王五\n\">王五</div>"
        val school = "<span id=\"siteName\"\n title=\"\n示例学院\n\" />"
        val profile = parseAccountProfile(base + school, null)
        assertEquals("王五", profile?.name)
        assertEquals("示例学院", profile?.school)
    }

    // ---- SSO 用户信息 JSON（真机上的主来源）----

    @Test fun readsPhoneNameAndSchoolFromUserInfoJson() {
        val json = """{"result":true,"msg":{"phone":"13812348000","name":"张三","schoolname":"示例大学"}}"""
        val profile = parseUserInfoJson(json)
        assertEquals("13812348000", profile?.phone)
        assertEquals("张三", profile?.name)
        assertEquals("示例大学", profile?.school)
    }

    @Test fun userInfoJsonRejectsLoggedOutResult() {
        val json = """{"result":false,"msg":{"phone":"13812348000"}}"""
        assertNull(parseUserInfoJson(json))
    }

    @Test fun userInfoJsonFallsBackToUnameWhenNameMissing() {
        val json = """{"result":true,"msg":{"uname":"李四","schoolname":"示例学院"}}"""
        assertEquals("李四", parseUserInfoJson(json)?.name)
        assertNull(parseUserInfoJson(json)?.phone)
    }

    @Test fun userInfoJsonIgnoresMalformedPhone() {
        val json = """{"result":true,"msg":{"phone":"12345","name":"王五"}}"""
        assertNull(parseUserInfoJson(json)?.phone)
        assertEquals("王五", parseUserInfoJson(json)?.name)
    }

    @Test fun userInfoJsonToleratesGarbage() {
        assertNull(parseUserInfoJson(null))
        assertNull(parseUserInfoJson(""))
        assertNull(parseUserInfoJson("<html>not json</html>"))
        assertNull(parseUserInfoJson("{\"result\":true}"))
        assertNull(parseUserInfoJson("{\"result\":true,\"msg\":{}}"))
    }
}
