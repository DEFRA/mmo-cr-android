package uk.gov.defra.mmocatchrecord.core.config

import android.content.Context
import android.content.res.AssetManager
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.kotlin.mock
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import timber.log.Timber
import uk.gov.defra.mmocatchrecord.core.network.MissingReferenceDataServiceUrlException
import uk.gov.defra.mmocatchrecord.feature.signin.data.MsalNativeAuthConfig
import java.io.ByteArrayInputStream
import java.io.FileNotFoundException

private const val CONFIG_ASSET = "mmocr_app_config.json"

class AppConfigurationTests {
    @Test
    fun `loads valid config once and exposes the normalized service root and startup metadata`() {
        val (configuration, assets) =
            configurationFor("""{"API_BASE_URL":"https://example.test","USE_STUB_AUTH":true}""")

        assertEquals("https://example.test/", configuration.requireApiBaseUrl())
        assertEquals(
            "https://example.test/reference-data-service/",
            configuration.requireReferenceDataServiceRootUrl(),
        )
        // Catch-recording hangs off the same shared base URL (ADR 0026) — mirrors reference data.
        assertEquals(
            "https://example.test/catch-recording-service/",
            configuration.requireCatchRecordingServiceRootUrl(),
        )
        assertEquals("example.test", configuration.apiHostForStartupLog())
        assertTrue(configuration.useStubAuth == true)
        configuration.useStubAuth
        verify(assets, times(1)).open(CONFIG_ASSET)
    }

    @Test
    fun `blank service root is retained but fails when reference data networking requests it`() {
        val configuration = configurationFor("""{"API_BASE_URL":"  ","USE_STUB_AUTH":false}""").first

        assertNull(configuration.apiHostForStartupLog())
        assertThrows(MissingReferenceDataServiceUrlException::class.java) {
            configuration.requireReferenceDataServiceRootUrl()
        }
        assertThrows(MissingReferenceDataServiceUrlException::class.java) {
            configuration.requireCatchRecordingServiceRootUrl()
        }
    }

    @Test
    fun `missing asset does not fail during startup metadata reads`() {
        val assets = mock<AssetManager>()
        whenever(assets.open(CONFIG_ASSET)).thenThrow(FileNotFoundException(CONFIG_ASSET))
        val configuration = configurationFor(assets)

        assertNull(configuration.apiHostForStartupLog())
        assertNull(configuration.useStubAuth)
        assertThrows(MissingReferenceDataServiceUrlException::class.java) {
            configuration.requireReferenceDataServiceRootUrl()
        }
        verify(assets, times(1)).open(CONFIG_ASSET)
    }

    @Test
    fun `malformed JSON does not fail during startup metadata reads`() {
        val configuration = configurationFor("{ invalid json").first

        assertNull(configuration.apiHostForStartupLog())
        assertNull(configuration.useStubAuth)
        assertThrows(MissingReferenceDataServiceUrlException::class.java) {
            configuration.requireReferenceDataServiceRootUrl()
        }
    }

    @Test
    fun `wrong property types make packaged configuration unavailable`() {
        val urlHasWrongType = configurationFor("""{"API_BASE_URL":42,"USE_STUB_AUTH":true}""").first
        val authHasWrongType =
            configurationFor(
                """{"API_BASE_URL":"https://example.test","USE_STUB_AUTH":"true"}""",
            ).first
        val authHasNonBooleanPrimitive =
            configurationFor("""{"API_BASE_URL":"https://example.test","USE_STUB_AUTH":1}""").first
        val rootHasWrongType = configurationFor("[]").first

        assertNull(urlHasWrongType.apiHostForStartupLog())
        assertNull(authHasWrongType.useStubAuth)
        assertNull(authHasNonBooleanPrimitive.useStubAuth)
        assertNull(rootHasWrongType.useStubAuth)
        assertThrows(MissingReferenceDataServiceUrlException::class.java) {
            urlHasWrongType.requireReferenceDataServiceRootUrl()
        }
        assertThrows(MissingReferenceDataServiceUrlException::class.java) {
            authHasWrongType.requireReferenceDataServiceRootUrl()
        }
        assertThrows(MissingReferenceDataServiceUrlException::class.java) {
            authHasNonBooleanPrimitive.requireReferenceDataServiceRootUrl()
        }
        assertThrows(MissingReferenceDataServiceUrlException::class.java) {
            rootHasWrongType.requireReferenceDataServiceRootUrl()
        }
    }

    @Test
    fun `sign-in settings build a provisioned MSAL config with the browser fallback`() {
        val configuration =
            configurationFor(
                """{"API_BASE_URL":"https://example.test/","USE_STUB_AUTH":false,"USE_FAKE_SIGN_IN":false,""" +
                    """"MSAL_CLIENT_ID":"client-1",""" +
                    """"MSAL_AUTHORITY_URL":"https://tenant.ciamlogin.com/tenant.onmicrosoft.com/",""" +
                    """"MSAL_REDIRECT_URI":"msauth://pkg/hash"}""",
            ).first

        val msal = Json.parseToJsonElement(configuration.msalNativeAuthConfigJson()).jsonObject

        assertFalse(configuration.useFakeSignIn!!)
        assertEquals("https://example.test/reference-data-service/", configuration.referenceDataServiceRootUrlOrNull())
        assertEquals("client-1", msal["client_id"]!!.jsonPrimitive.content)
        val authority = msal["authorities"]!!.jsonArray.single().jsonObject
        assertEquals("CIAM", authority["type"]!!.jsonPrimitive.content)
        assertEquals(
            "https://tenant.ciamlogin.com/tenant.onmicrosoft.com/",
            authority["authority_url"]!!.jsonPrimitive.content,
        )
        assertEquals("msauth://pkg/hash", msal["redirect_uri"]!!.jsonPrimitive.content)
        assertEquals("BROWSER", msal["authorization_user_agent"]!!.jsonPrimitive.content)
        assertEquals(false, msal["logging"]!!.jsonObject["pii_enabled"]!!.jsonPrimitive.boolean)
        assertTrue(MsalNativeAuthConfig.isProvisioned(configuration.msalNativeAuthConfigJson()))
    }

    @Test
    fun `msalApiScope is trimmed when present and blank when blank or absent or unavailable`() {
        val base = """{"API_BASE_URL":"https://example.test/","USE_STUB_AUTH":false"""
        val present = configurationFor(base + ""","MSAL_API_SCOPE":" api://app/access_as_user "}""").first
        val blank = configurationFor(base + ""","MSAL_API_SCOPE":"  "}""").first
        val absent = configurationFor("$base}").first
        val unavailable = configurationFor("[]").first

        assertEquals("api://app/access_as_user", present.msalApiScope())
        assertEquals("", blank.msalApiScope())
        assertEquals("", absent.msalApiScope())
        assertEquals("", unavailable.msalApiScope())
    }

    @Test
    fun `missing or blank sign-in settings give an unprovisioned MSAL config and no fake sign-in`() {
        val blank =
            configurationFor(
                """{"API_BASE_URL":"","USE_STUB_AUTH":false,"USE_FAKE_SIGN_IN":true,""" +
                    """"MSAL_CLIENT_ID":" ","MSAL_AUTHORITY_URL":""}""",
            ).first
        val absent = configurationFor("""{"API_BASE_URL":"https://example.test/","USE_STUB_AUTH":true}""").first
        val unavailable = configurationFor("[]").first

        assertTrue(blank.useFakeSignIn!!)
        assertNull(blank.referenceDataServiceRootUrlOrNull())
        assertFalse(MsalNativeAuthConfig.isProvisioned(blank.msalNativeAuthConfigJson()))
        val noRedirect = Json.parseToJsonElement(blank.msalNativeAuthConfigJson()).jsonObject
        assertFalse(noRedirect.containsKey("redirect_uri"))
        assertFalse(absent.useFakeSignIn!!)
        assertFalse(MsalNativeAuthConfig.isProvisioned(absent.msalNativeAuthConfigJson()))
        assertNull(unavailable.useFakeSignIn)
        assertFalse(MsalNativeAuthConfig.isProvisioned(unavailable.msalNativeAuthConfigJson()))
    }

    @Test
    fun `reset code lifetime defaults to five minutes when the key is absent or the config is unavailable`() {
        val absent = configurationFor("""{"API_BASE_URL":"https://example.test","USE_STUB_AUTH":true}""").first
        val unavailable = configurationFor("{ invalid json").first

        assertEquals(5, absent.passwordResetCodeLifetimeMinutes())
        assertEquals(5, unavailable.passwordResetCodeLifetimeMinutes())
    }

    @Test
    fun `reset code lifetime reads a valid packaged value`() {
        val configuration =
            configurationFor(
                lifetimeJson("15"),
            ).first

        assertEquals(15, configuration.passwordResetCodeLifetimeMinutes())
    }

    @Test
    fun `reset code lifetime falls back to the default for blank, non-numeric or out-of-range values`() {
        listOf("", "abc", "0", "-3", "61").forEach { value ->
            val configuration =
                configurationFor(
                    lifetimeJson(value),
                ).first

            assertEquals(value, 5, configuration.passwordResetCodeLifetimeMinutes())
        }
    }

    @Test
    fun `record pull is off when the key is absent, false or the config is unavailable and on only when true`() {
        val base = "\"API_BASE_URL\":\"https://example.test\",\"USE_STUB_AUTH\":true"

        assertFalse(configurationFor("{$base}").first.enableRecordPull)
        assertFalse(configurationFor("{$base,\"ENABLE_RECORD_PULL\":false}").first.enableRecordPull)
        assertFalse(configurationFor("{ invalid json").first.enableRecordPull)
        assertTrue(configurationFor("{$base,\"ENABLE_RECORD_PULL\":true}").first.enableRecordPull)
    }

    @Test
    fun `offline grace period parses valid values and trims whitespace`() {
        mapOf("14" to 14, "7" to 7, "1" to 1, "90" to 90, " 14 " to 14, " 30 " to 30).forEach { (raw, expected) ->
            assertEquals(raw, expected, configurationFor(graceJson("\"$raw\"")).first.offlineGracePeriodDays())
        }
    }

    @Test
    fun `offline grace period falls back to 14 for invalid or out of range values`() {
        listOf("0", "91", "-3", "abc", "", "1.5", "14 days").forEach { raw ->
            assertEquals(raw, 14, configurationFor(graceJson("\"$raw\"")).first.offlineGracePeriodDays())
        }
        // A JSON number rather than a string is not accepted, matching every other string-typed key.
        assertEquals(14, configurationFor(graceJson("7")).first.offlineGracePeriodDays())
    }

    @Test
    fun `offline grace period defaults to 14 when the key or the whole config is missing`() {
        val base = """{"API_BASE_URL":"https://example.test","USE_STUB_AUTH":true}"""

        assertEquals(14, configurationFor(base).first.offlineGracePeriodDays())
        assertEquals(14, configurationFor("{ invalid json").first.offlineGracePeriodDays())
        val assets = mock<AssetManager>()
        whenever(assets.open(CONFIG_ASSET)).thenThrow(FileNotFoundException("missing"))
        assertEquals(14, configurationFor(assets).offlineGracePeriodDays())
    }

    @Test
    fun `an invalid offline grace period logs one redacted warning naming only the key`() {
        val logs = mutableListOf<String>()
        val tree =
            object : Timber.Tree() {
                override fun log(
                    priority: Int,
                    tag: String?,
                    message: String,
                    t: Throwable?,
                ) {
                    logs += message
                }
            }
        Timber.plant(tree)
        try {
            configurationFor(graceJson("\"banana-12345\"")).first.offlineGracePeriodDays()
            configurationFor(graceJson("\"14\"")).first.offlineGracePeriodDays()
        } finally {
            Timber.uproot(tree)
        }

        assertEquals(1, logs.size)
        assertTrue(logs.single().contains("OFFLINE_GRACE_PERIOD_DAYS"))
        assertFalse(logs.single().contains("banana"))
    }

    @Test
    fun `a blank, whitespace or non-string offline grace period defaults silently without a warning`() {
        val logs = mutableListOf<String>()
        val tree =
            object : Timber.Tree() {
                override fun log(
                    priority: Int,
                    tag: String?,
                    message: String,
                    t: Throwable?,
                ) {
                    logs += message
                }
            }
        Timber.plant(tree)
        try {
            listOf("\"\"", "\"   \"", "7").forEach { raw ->
                assertEquals(raw, 14, configurationFor(graceJson(raw)).first.offlineGracePeriodDays())
            }
        } finally {
            Timber.uproot(tree)
        }

        assertTrue(logs.toString(), logs.isEmpty())
    }

    private fun graceJson(value: String) =
        """{"API_BASE_URL":"https://example.test","USE_STUB_AUTH":true,"OFFLINE_GRACE_PERIOD_DAYS":$value}"""

    private fun lifetimeJson(value: String) =
        """{"API_BASE_URL":"https://example.test","USE_STUB_AUTH":true,"RESET_CODE_LIFETIME_MINUTES":"$value"}"""

    @Test
    fun `record pdf is off when absent, false, mistyped or config unavailable and on only when true`() {
        val base = "\"API_BASE_URL\":\"https://example.test\",\"USE_STUB_AUTH\":true"

        assertFalse(configurationFor("{$base}").first.enableRecordPdf)
        assertFalse(configurationFor("{$base,\"ENABLE_RECORD_PDF\":false}").first.enableRecordPdf)
        assertFalse(configurationFor("{$base,\"ENABLE_RECORD_PDF\":\"true\"}").first.enableRecordPdf)
        assertFalse(configurationFor("{ invalid json").first.enableRecordPdf)
        assertTrue(configurationFor("{$base,\"ENABLE_RECORD_PDF\":true}").first.enableRecordPdf)
    }

    private fun configurationFor(contents: String): Pair<AppConfiguration, AssetManager> {
        val assets = mock<AssetManager>()
        whenever(assets.open(CONFIG_ASSET)).thenReturn(ByteArrayInputStream(contents.toByteArray()))
        return configurationFor(assets) to assets
    }

    private fun configurationFor(assets: AssetManager): AppConfiguration {
        val context = mock<Context>()
        whenever(context.assets).thenReturn(assets)
        return AppConfiguration(context)
    }
}
