package net.vash.ft8cbdroid.validation

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.database.sqlite.SQLiteDatabase
import android.os.Bundle
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import kotlinx.coroutines.runBlocking
import net.vash.ft8cbdroid.MainActivity
import net.vash.ft8cbdroid.core.logbook.*
import net.vash.ft8cbdroid.logbook.SqliteQsoLogRepository
import org.json.JSONObject

/** Run both stages with one unique token and a process stop in between. No audio or TX. */
class DesktopLogPhoneChecks(private val test: Instrumentation, private val run: String, private val cold: Boolean) {
    private val context get() = test.targetContext
    private fun main(block: () -> Unit) = test.runOnMainSync { block() }
    private fun await(label: String, condition: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + 12000
        while (!condition()) {
            check(SystemClock.elapsedRealtime() < deadline) { "Timed out waiting for $label" }
            SystemClock.sleep(60)
        }
    }
    private fun contains(node: AccessibilityNodeInfo?, text: String): Boolean {
        if (node == null) return false
        if (node.text?.toString() == text) return true
        return (0 until node.childCount).any { contains(node.getChild(it), text) }
    }
    private fun click(label: String) = PhoneNavigation.click(test, label)
    private fun DataOutputStream.field(value: String) {
        val bytes = value.toByteArray()
        writeInt(bytes.size)
        write(bytes)
    }
    private fun packet(type: Int, body: DataOutputStream.() -> Unit) = ByteArrayOutputStream().also { bytes ->
        DataOutputStream(bytes).use {
            it.writeInt(0xadbccbda.toInt()); it.writeInt(3); it.writeInt(type); it.field("log-test"); it.body()
        }
    }.toByteArray()

    fun run() {
        val report = JSONObject().put("run", run)
        var activity: MainActivity? = null
        var remove: String? = null
        var stop: (() -> Unit)? = null
        val scenario = if (cold) "desktop-log-cold" else "desktop-log"
        try {
            require(run.matches(Regex("[a-zA-Z0-9-]{8,64}")))
            if (!cold) report.put("store", runBlocking { LogbookStoreChecks.run(context, run) })
            val screen = test.startActivitySync(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
            activity = screen
            val runtime = screen.receiveRuntime
            val lan = runtime.lan
            val log = runtime.logbook
            fun connection() = lan.uiState.value.connection
            fun snapshot() = log.uiState.value.snapshot
            await("startup") { runtime.profiles.uiState.value.ready && log.uiState.value.workedAvailable && !log.uiState.value.busy }
            check(!runtime.session.uiState.value.active && !runtime.manual.uiState.value.hasTxOperation && connection().inbox == null)
            val before = snapshot()
            val source = runtime.profiles.uiState.value.receiveLan
            val port = DatagramSocket(0).use { it.localPort }
            stop = {
                main { runtime.stop() }
                await("stop") { !lan.uiState.value.active && !runtime.session.uiState.value.active }
                main { runtime.profiles.temporarySource(source) }
            }
            main {
                runtime.time.cancel()
                runtime.profiles.temporarySource(true)
                lan.changePort(port.toString())
                lan.changeAddress("127.0.0.1")
                lan.start()
            }
            await("socket") { lan.uiState.value.active }
            DatagramSocket().use { socket ->
                fun send(data: ByteArray) = socket.send(DatagramPacket(data, data.size, InetAddress.getByName("127.0.0.1"), port))
                val qso = packet(5) {
                    writeLong(2461042); writeInt(123); writeByte(1)
                    field("26AT101"); field(""); writeLong(27265000); field("FT8")
                    field("-07"); field("+03"); field(""); field(run); field("")
                    writeLong(2461041); writeInt(86355123); writeByte(1)
                    field(""); field("1AT106"); field("JN44")
                }
                val adif = packet(12) {
                    field("<CALL:7>26AT101<STATION_CALLSIGN:6>1AT106<MODE:3>FT8<QSO_DATE:8>20251231<TIME_ON:6>235915<FREQ:6>27.265<EOR>")
                }
                send(packet(0) { writeInt(3); field("fixture"); field("test") })
                await("heartbeat") { connection().peer != null }
                send(qso)
                PhoneNavigation.open(test, "Logbook")
                click("Select desktop for log")
                await("selection") { connection().inbox != null }
                send(packet(2) {
                    writeBoolean(true); writeInt(12000); writeInt(-7); writeDouble(.3); writeInt(700)
                    field("~"); field("CQ 26AT101"); writeBoolean(false); writeBoolean(false)
                })
                await("decode") { connection().decodes.isNotEmpty() }
                check(connection().inbox!!.contacts.isEmpty() && snapshot() == before)
                repeat(2) { send(adif); send(qso) }
                await("one combined preview") { connection().inbox?.contacts?.singleOrNull()?.sources?.size == 2 }
                val row = connection().inbox!!.contacts.single().record
                check(row.details.notes == run && snapshot() == before)
                report.put("selection_decode_and_pair_deduplication", true)
                if (cold) {
                    val saved = before.records.single { it.id == row.id }
                    check(saved.origin == QsoOrigin.WSJT_CB_LAN && saved.details.notes == "Edited $run" && saved.version == 2)
                    remove = row.id
                    await("replay blocked") {
                        val root = PhoneNavigation.root(test)
                        contains(root, "Saved version kept · desktop data differs") && !contains(root, "Review desktop QSO")
                    }
                    check(snapshot() == before)
                    report.put("cold_replay_kept_edited_contact", true)
                } else {
                    check(before.records.none { it.id == row.id } && before.pending.none { it.id == row.id })
                    click("Review desktop QSO"); click("Cancel")
                    check(snapshot() == before)
                    remove = row.id
                    click("Review desktop QSO"); click("Import contact")
                    await("import") { row in snapshot().records && !log.uiState.value.busy }
                    val exported = Adif.encode(listOf(row), AdifBandPolicy.WSJT_CB_11M)
                    val reimport = QsoLogSnapshot(Adif.decode(exported).records)
                    check(logMergeRows(snapshot(), reimport).single().status == LogEntryStatus.DUPLICATE)
                    check(row in LogBackup.decode(LogBackup.encode(snapshot())).records)
                    main {
                        log.editRecord(row.id)
                        log.edit { it.copy(notes = "Edited $run", dialConfirmed = true) }
                        log.save()
                    }
                    await("local edit") { snapshot().records.any { it.id == row.id && it.version == 2 } && !log.uiState.value.busy }
                    report.put("cancel_import_adif_backup_and_edit", true)
                }
                click("Stop and discard previews")
                await("discard") { connection().inbox == null }
            }
            report.put("result", "PASS")
        } catch (e: Throwable) {
            report.put("result", "FAIL").put("error", e.toString()).put("line", e.stackTrace.firstOrNull { it.fileName == "DesktopLogPhoneChecks.kt" }?.lineNumber)
        } finally {
            runCatching {
                stop?.invoke()
                if (cold || report.optString("result") != "PASS") remove?.let { id ->
                    SQLiteDatabase.openDatabase(context.getDatabasePath(SqliteQsoLogRepository.DATABASE_NAME).path,
                        null, SQLiteDatabase.OPEN_READWRITE).use { db ->
                        val count = db.delete("qsos", "id=? AND origin=? AND notes IN (?,?)",
                            arrayOf(id, QsoOrigin.WSJT_CB_LAN.name, run, "Edited $run"))
                        if (cold) check(count == 1)
                    }
                }
            }.onFailure { report.put("cleanup_error", it.toString()) }
            activity?.let { main { it.finish() } }
            File(context.cacheDir, "$scenario-report.json").writeText(report.toString())
        }
        test.finish(if (report.optString("result") == "PASS" && !report.has("cleanup_error")) Activity.RESULT_OK else Activity.RESULT_CANCELED, Bundle())
    }
}
