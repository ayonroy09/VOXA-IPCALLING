package com.voxa.sip

import com.google.gson.JsonParser
import com.voxa.sip.data.local.AppDatabase
import com.voxa.sip.data.local.Converters
import com.voxa.sip.data.local.DATABASE_VERSION
import com.voxa.sip.data.local.MigrationDdl
import com.voxa.sip.data.model.CallIntegrationMode
import com.voxa.sip.data.model.EncryptionLevel
import com.voxa.sip.data.model.RedirectionBehavior
import com.voxa.sip.data.model.SipAccount
import com.voxa.sip.data.model.SrtpMode
import com.voxa.sip.data.model.Transport
import com.voxa.sip.data.repository.BalanceRepository
import com.voxa.sip.service.CallEncryptionHelper
import com.voxa.sip.service.CallRedirectionPolicy
import com.voxa.sip.service.LivePcm
import com.voxa.sip.service.PcmRingBuffer
import com.voxa.sip.service.TelecomHelper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

import java.io.File

class VoxaPhase2Test {

    @Test
    fun balanceRepositoryStrictDomainMatchingPreventsCredentialLeak() {
        val amarIp = SipAccount(domain = "sip.amarip.net", balanceEnabled = true)
        assertTrue(BalanceRepository.isBalanceSupported(amarIp))
        assertEquals("৳", BalanceRepository.resolveCurrencySymbol(amarIp))

        val webVoice = SipAccount(domain = "103.129.202.202", balanceEnabled = true)
        assertTrue(BalanceRepository.isBalanceSupported(webVoice))
        assertEquals("৳", BalanceRepository.resolveCurrencySymbol(webVoice))

        val unknownPbx = SipAccount(domain = "pbx.mycompany.local", balanceEnabled = true)
        assertFalse(BalanceRepository.isBalanceSupported(unknownPbx))
        assertEquals("$", BalanceRepository.resolveCurrencySymbol(unknownPbx))

        val customHttpRejected = SipAccount(
            domain = "pbx.mycompany.local",
            balanceEnabled = true,
            balanceApiUrl = "http" + "://insecure.local/login"
        )
        assertFalse(BalanceRepository.isBalanceSupported(customHttpRejected))

        val customHttpsAllowed = SipAccount(
            domain = "pbx.mycompany.local",
            balanceEnabled = true,
            balanceApiUrl = "https" + "://billing.mycompany.local/api/login",
            currencySymbol = "€"
        )
        assertTrue(BalanceRepository.isBalanceSupported(customHttpsAllowed))
        assertEquals("€", BalanceRepository.resolveCurrencySymbol(customHttpsAllowed))
    }

    @Test
    fun callEncryptionHelperDetectsTlsAndSrtpFromCallDump() {
        val fullDump = """
            [CONFIRMED] To: <sips:1002@pbx.local>
            #0 audio PCMU @8kHz, sendrecv, peer=198.51.100.10:4000
            SRTP status: active, crypto-suite=AES_CM_128_HMAC_SHA1_80
        """.trimIndent()
        val fullInfo = CallEncryptionHelper.inspectCallDump(
            dumpText = fullDump,
            accountTransport = Transport.TLS,
            remoteUri = "sips:1002@pbx.local"
        )
        assertTrue(fullInfo.isSignalingEncrypted)
        assertTrue(fullInfo.isMediaEncrypted)
        assertEquals(EncryptionLevel.FULL_TLS_SRTP, fullInfo.encryptionLevel)
        assertEquals("AES_CM_128_HMAC_SHA1_80", fullInfo.encryptionSuite)

        val unencrypted = CallEncryptionHelper.inspectCallDump(
            dumpText = "#0 audio PCMU @8kHz, SRTP: none",
            accountTransport = Transport.UDP,
            remoteUri = "sip:1002@pbx.local"
        )
        assertEquals(EncryptionLevel.UNENCRYPTED, unencrypted.encryptionLevel)
        assertTrue(
            CallEncryptionHelper.isMandatoryEncryptionViolated(
                SipAccount(srtpMode = SrtpMode.MANDATORY),
                unencrypted
            )
        )
        assertFalse(
            CallEncryptionHelper.isMandatoryEncryptionViolated(
                SipAccount(srtpMode = SrtpMode.OPTIONAL),
                unencrypted
            )
        )
    }

    @Test
    fun callRedirectionPolicyAlwaysBypassesEmergencyNumbers() {
        for (emergency in listOf("999", "911", "112", "100")) {
            val action = CallRedirectionPolicy.evaluate(
                rawNumber = emergency,
                isSystemEmergency = false,
                integrationMode = CallIntegrationMode.CALL_REDIRECTION,
                behavior = RedirectionBehavior.ALWAYS_SIP,
                prefixCsv = "*",
                hasEnabledSipAccount = true
            )
            assertEquals(CallRedirectionPolicy.Action.PLACE_UNMODIFIED, action)
        }

        val askAction = CallRedirectionPolicy.evaluate(
            rawNumber = "+8801711223344",
            isSystemEmergency = false,
            integrationMode = CallIntegrationMode.CALL_REDIRECTION,
            behavior = RedirectionBehavior.ASK_EVERY_TIME,
            prefixCsv = "+880",
            hasEnabledSipAccount = true
        )
        assertEquals(CallRedirectionPolicy.Action.SHOW_CHOOSER, askAction)

        val prefixMatch = CallRedirectionPolicy.evaluate(
            rawNumber = "+8801711223344",
            isSystemEmergency = false,
            integrationMode = CallIntegrationMode.CALL_REDIRECTION,
            behavior = RedirectionBehavior.PREFIX_RULES_ONLY,
            prefixCsv = "+880,096",
            hasEnabledSipAccount = true
        )
        assertEquals(CallRedirectionPolicy.Action.REDIRECT_TO_VOXA, prefixMatch)

        val prefixMiss = CallRedirectionPolicy.evaluate(
            rawNumber = "+14155550100",
            isSystemEmergency = false,
            integrationMode = CallIntegrationMode.CALL_REDIRECTION,
            behavior = RedirectionBehavior.PREFIX_RULES_ONLY,
            prefixCsv = "+880,096",
            hasEnabledSipAccount = true
        )
        assertEquals(CallRedirectionPolicy.Action.PLACE_UNMODIFIED, prefixMiss)
    }

    @Test
    fun sipPushManagerBuildsRfc8599ParamsAndBatteryTimings() {
        assertEquals(
            "",
            com.voxa.sip.service.SipPushManager.buildRfc8599ContactParams(
                pushEnabled = false,
                provider = "fcm",
                appParam = "com.voxa.sip",
                token = "tok123"
            )
        )
        assertEquals(
            ";pn-provider=fcm;pn-param=com.voxa.sip;pn-prid=tok123",
            com.voxa.sip.service.SipPushManager.buildRfc8599ContactParams(
                pushEnabled = true,
                provider = "FCM",
                appParam = "com.voxa.sip",
                token = "tok123"
            )
        )
        val (regTimeoutUdp, udpKa) = com.voxa.sip.service.SipPushManager.resolveKeepAliveTimings(
            com.voxa.sip.data.model.BatteryProfile.BALANCED,
            isUdp = true
        )
        assertEquals(600, regTimeoutUdp)
        assertEquals(55, udpKa)

        val (regTimeoutTls, tlsKa) = com.voxa.sip.service.SipPushManager.resolveKeepAliveTimings(
            com.voxa.sip.data.model.BatteryProfile.ULTRA_SAVER,
            isUdp = false
        )
        assertEquals(1800, regTimeoutTls)
        assertEquals(0, tlsKa)
    }

    @Test
    fun simDefaultWarningOnlyWhenVoxaEnabledButNotDefault() {
        // Voxa account not enabled in system settings -> no warning (setup card covers it).
        assertFalse(TelecomHelper.shouldWarnSimIsDefault(systemAccountEnabled = false, isVoxaDefault = false))
        assertFalse(TelecomHelper.shouldWarnSimIsDefault(systemAccountEnabled = false, isVoxaDefault = true))

        // Voxa enabled and it IS the default -> no warning needed.
        assertFalse(TelecomHelper.shouldWarnSimIsDefault(systemAccountEnabled = true, isVoxaDefault = true))

        // Voxa enabled but the SIM is the user's default tel: account -> warn.
        assertTrue(TelecomHelper.shouldWarnSimIsDefault(systemAccountEnabled = true, isVoxaDefault = false))

        // Unknown state (missing permission / no default) -> never warn.
        assertFalse(TelecomHelper.shouldWarnSimIsDefault(systemAccountEnabled = true, isVoxaDefault = null))
    }

    // --- Regression: database migration / crash fixes (4.3.1) ---

    /**
     * Upgrading from database version 2 to 3 must create the `contacts` table. The
     * migration used to skip it, so Room's post-migration schema validation threw and
     * the app died on every launch after an update.
     */
    @Test
    fun contactsTableIsCreatedWhenUpgradingFromDatabaseVersionTwo() {
        assertEquals(
            listOf(MigrationDdl.CREATE_CONTACTS),
            AppDatabase.contactsMigrationStatements(emptySet())
        )

        // A half-built table cannot be repaired with ALTER TABLE (it has no primary
        // key), so it is rebuilt; the repository re-syncs it from the address book.
        assertEquals(
            listOf("DROP TABLE IF EXISTS `contacts`", MigrationDdl.CREATE_CONTACTS),
            AppDatabase.contactsMigrationStatements(setOf("id", "name"))
        )

        // Already correct: running the migration again must not touch user favorites.
        assertTrue(
            AppDatabase.contactsMigrationStatements(MigrationDdl.CONTACTS_COLUMNS).isEmpty()
        )
    }

    /**
     * Every entity Room validates after a migration must have DDL that matches the
     * exported schema exactly, so a future entity or column cannot ship without one.
     */
    @Test
    fun everyEntityTableIsCreatedByMigrationDdlAndMatchesSchema() {
        val schemaFile = latestExportedSchema()
        assertTrue("Exported Room schema not found", schemaFile != null)
        val database = JsonParser.parseString(schemaFile!!.readText())
            .asJsonObject["database"].asJsonObject
        assertEquals("Exported schema version", DATABASE_VERSION, database["version"].asInt)
        val entities = database["entities"].asJsonArray

        entities.forEach { element ->
            val entity = element.asJsonObject
            val table = entity["tableName"].asString
            val ddl: String = MigrationDdl.tables[table]
                ?: throw AssertionError("No migration DDL for entity table `$table`")

            val ddlColumns = parseCreateTableColumns(ddl)
            entity["fields"].asJsonArray.forEach { fieldElement ->
                val field = fieldElement.asJsonObject
                val column = field["columnName"].asString
                val affinity = field["affinity"].asString
                val notNull = field["notNull"]?.asBoolean ?: false
                val actual = ddlColumns[column]
                assertTrue("Migration DDL for `$table` is missing column `$column`", actual != null)
                assertEquals("Affinity of `$table`.`$column`", affinity, actual!!.first)
                assertEquals("NOT NULL of `$table`.`$column`", notNull, actual.second)
            }

            val primaryKey = entity["primaryKey"].asJsonObject["columnNames"].asJsonArray
            primaryKey.forEach { key ->
                assertTrue(
                    "Migration DDL for `$table` is missing PRIMARY KEY(`${key.asString}`)",
                    ddl.contains("PRIMARY KEY(`${key.asString}`)")
                )
            }
        }
    }

    /**
     * Installs that already ran the broken 2 -> 3 migration are stamped at version 3
     * with no `contacts` table. They never re-run that migration, so only a version
     * bump repairs them: 3 -> 4 must exist and must be joined to every other step.
     */
    @Test
    fun contactsTableIsRepairedForInstallationsAlreadyOnDatabaseVersionThree() {
        val steps = AppDatabase.MIGRATIONS.map { it.startVersion to it.endVersion }.sortedBy { it.first }
        assertEquals(
            "Every upgrade step from 1 to $DATABASE_VERSION needs a migration",
            (1 until DATABASE_VERSION).map { it to it + 1 },
            steps
        )

        // What the 3 -> 4 step does to a database that is missing the table.
        assertEquals(
            listOf(MigrationDdl.CREATE_CONTACTS),
            AppDatabase.contactsMigrationStatements(emptySet())
        )
        // And to a v2-era call log that predates the disconnect columns.
        assertEquals(
            listOf(
                "ALTER TABLE `call_logs` ADD COLUMN `disconnectCode` INTEGER",
                "ALTER TABLE `call_logs` ADD COLUMN `disconnectReason` TEXT"
            ),
            AppDatabase.callLogsMigrationStatements(setOf("id", "accountId"))
        )
        assertTrue(
            AppDatabase.callLogsMigrationStatements(
                setOf("id", "disconnectCode", "disconnectReason")
            ).isEmpty()
        )
    }

    private fun latestExportedSchema(): File? {
        val dir = listOf(
            "schemas/com.voxa.sip.data.local.AppDatabase",
            "app/schemas/com.voxa.sip.data.local.AppDatabase"
        ).map(::File).firstOrNull { it.isDirectory } ?: return null
        return dir.listFiles { file -> file.name.endsWith(".json") }
            ?.maxByOrNull { it.name.removeSuffix(".json").toIntOrNull() ?: 0 }
    }

    private fun parseCreateTableColumns(ddl: String): Map<String, Pair<String, Boolean>> {
        val columnPattern = Regex("`([A-Za-z0-9_]+)`\\s+(TEXT|INTEGER|REAL|BLOB)(\\s+NOT NULL)?")
        return columnPattern.findAll(ddl).associate { match ->
            val column = match.groups[1]?.value ?: ""
            val affinity = match.groups[2]?.value ?: ""
            val notNull = match.groups[3] != null
            column to (affinity to notNull)
        }
    }

    /**
     * Reading a contact row must never throw: legacy rows stored a raw number instead
     * of a JSON list, and a corrupt row used to crash the contacts query.
     */
    @Test
    fun contactNumbersConverterNeverThrowsOnLegacyOrCorruptRows() {
        val converters = Converters()

        assertEquals(emptyList<String>(), converters.toStringList(null))
        assertEquals(emptyList<String>(), converters.toStringList(""))
        assertEquals(emptyList<String>(), converters.toStringList("   "))
        assertEquals(emptyList<String>(), converters.toStringList("null"))
        assertEquals(emptyList<String>(), converters.toStringList("{\"bad\":"))

        // Rows written by older builds kept a single raw number.
        assertEquals(listOf("01729979896"), converters.toStringList("01729979896"))

        val numbers = listOf("+8801712345678", "01898765432")
        assertEquals(numbers, converters.toStringList(converters.fromStringList(numbers)))
        assertEquals("[]", converters.fromStringList(null))
    }

    /**
     * Regression: the live capture port sized its outbound frame from the (empty)
     * frame buffer PJSIP handed it instead of the byte count PJSIP requested, so
     * pjsua2 copied zero bytes and the far end heard pure silence for the whole call.
     */
    @Test
    fun liveCapturePortBuildsTheFrameSizePjsipRequests() {
        val ring = PcmRingBuffer(LivePcm.RING_BYTES)
        val pcm = ByteArray(LivePcm.FRAME_BYTES) { (it and 0xff).toByte() }
        ring.write(pcm, pcm.size)

        val frame = LivePcm.frameSamples(LivePcm.FRAME_BYTES.toLong(), ring)

        assertEquals(LivePcm.FRAME_BYTES, frame.size)
        // Byte i of the ring arrives as unsigned value i, in order, 16-bit LE untouched.
        for (i in pcm.indices) assertEquals((pcm[i].toInt() and 0xff), frame[i].toInt())
        assertEquals(0, ring.buffered)

        // A nonsense request size must not produce a zero-length (silent) frame.
        assertEquals(
            LivePcm.FRAME_BYTES,
            LivePcm.frameSamples(0L, PcmRingBuffer(64)).size
        )
    }

    @Test
    fun pcmRingBufferPinsLatencyAndSendsSilenceOnUnderrun() {
        val ring = PcmRingBuffer(8)

        // Under-run: nothing queued yet -> silence, not stale audio.
        val silent = ShortArray(4)
        assertEquals(0, ring.readInto(silent))
        for (s in silent) assertEquals(0, s.toInt())

        // Over-run: writing 12 bytes into a 8-byte ring keeps only the newest 8,
        // so the far end's delay can never grow past one ring.
        ring.write(ByteArray(12) { it.toByte() }, 12)
        assertEquals(8, ring.buffered)
        val out = ShortArray(8)
        assertEquals(8, ring.readInto(out))
        assertEquals(listOf(4, 5, 6, 7, 8, 9, 10, 11), out.map { it.toInt() })
        assertEquals(0, ring.buffered)
    }

    @Test
    fun livePcmZeroAmplitudeDetectionDetectsDeadSourcesWhilePassingSpeech() {
        assertTrue(LivePcm.isZeroAmplitudeChunk(ShortArray(320) { 0 }, 320))
        assertTrue(LivePcm.isZeroAmplitudeChunk(shortArrayOf(-1, 0, 1, 0), 4))
        assertTrue(LivePcm.isZeroAmplitudeChunk(shortArrayOf(50), 0))
        assertTrue(LivePcm.isZeroAmplitudeChunk(shortArrayOf(0, 0, 25, 0), 4))
        assertTrue(LivePcm.isZeroAmplitudeChunk(shortArrayOf(0, -120, 246), 3))
        assertFalse(LivePcm.isZeroAmplitudeChunk(shortArrayOf(0, 0, LivePcm.SILENCE_PEAK_THRESHOLD.toShort().inc(), 0), 4))
        assertFalse(LivePcm.isZeroAmplitudeChunk(shortArrayOf(0, -1200, 0), 3))
    }
}
