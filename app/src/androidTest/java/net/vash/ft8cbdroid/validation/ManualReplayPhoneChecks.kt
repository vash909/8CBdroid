package net.vash.ft8cbdroid.validation

import android.app.Instrumentation
import android.content.Intent
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Modifier
import androidx.lifecycle.ViewModelProvider
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import net.vash.ft8cbdroid.MainActivity
import net.vash.ft8cbdroid.core.logbook.*
import net.vash.ft8cbdroid.dsp.NativeFt8Engine
import net.vash.ft8cbdroid.logbook.*
import org.json.JSONObject

/** All audio stays in memory. Only the disposable replay log receives fixture contacts. */
fun checkManualReplay(test: Instrumentation, run: String, report: JSONObject) {
    val context = test.targetContext
    val name = "manual-replay-$run.db"
    check(!context.getDatabasePath(name).exists())
    val fixture = test.context.assets.open("qso-progression.tsv").bufferedReader().use { it.readLines() }
    val activity = test.startActivitySync(Intent(context, MainActivity::class.java)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
    var repo = SqliteQsoLogRepository(context, name)
    try {
        val entries = runBlocking {
            withTimeout(180_000) { ManualReplay(fixture, NativeFt8Engine(), Dispatchers.Default).run() }
        }
        check(entries.size == 6 && entries.distinctBy { it.id }.size == 6)
        report.put("completed", entries.size).put("interrupted", 3)
        val first = entries.first()
        runBlocking { repo.stage(first) }
        lateinit var log: LogbookViewModel
        test.runOnMainSync {
            log = ViewModelProvider(activity, LogbookViewModel.factory(repo))["replay", LogbookViewModel::class.java]
            activity.setContent {
                MaterialTheme {
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        LogbookPanel(log.uiState.collectAsState().value, log, null, 27_265_000)
                    }
                }
            }
        }
        fun await(predicate: (LogbookState) -> Boolean) = runBlocking {
            withTimeout(8000) { log.uiState.first(predicate) }
        }
        await { it.loaded && !it.busy }
        fun click(label: String) = PhoneNavigation.click(test, label)
        click("Review and log")
        click("Cancel")
        check(await { it.draft == null }.snapshot.pending.single() == first)
        click("Review and log")
        click("Confirm actual radio dial frequency")
        click("Save QSO")
        check(await { !it.busy && it.draft == null }.snapshot.records.single().details == first.details)
        runBlocking {
            for (entry in entries.drop(1)) {
                repo.stage(entry)
                repo.save(SaveQso(entry.id, entry.details, entry.id, dialConfirmed = true))
                repo.stage(entry)
            }
            repo.close()
            repo = SqliteQsoLogRepository(context, name)
            val snapshot = repo.read()
            check(snapshot.pending.isEmpty() && snapshot.records.size == entries.size)
            val saved = entries.map { entry ->
                snapshot.records.single { it.completionId == entry.id }.also {
                    check(it.details == entry.details && it.origin == QsoOrigin.LOCAL_AUDIO)
                }
            }
            verifyReplayAdif(saved)
        }
        report.put("review_reopen_adif", true).put("physical_usb", false)
    } finally {
        test.runOnMainSync { activity.finish() }
        repo.close()
        context.deleteDatabase(name)
    }
}
