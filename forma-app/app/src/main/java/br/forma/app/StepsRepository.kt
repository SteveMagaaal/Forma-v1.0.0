package br.forma.app

import android.content.Context
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.request.AggregateRequest
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

val READ_STEPS: String = HealthPermission.getReadPermission(StepsRecord::class)

data class SourceInfo(val name: String, val steps: Long)

/** Nomes amigáveis das origens mais comuns (app que gravou o dado no Health Connect). */
fun friendly(pkg: String): String = when {
    pkg == "com.xiaomi.wearable" -> "Mi Fitness"
    pkg == "com.xiaomi.hm.health" -> "Zepp Life"
    pkg == "com.sec.android.app.shealth" -> "Samsung Health"
    pkg == "com.google.android.apps.fitness" -> "Google Fit"
    pkg == "android" || pkg.startsWith("com.android.healthconnect.phone") -> "Celular"
    else -> pkg
}

class StepsRepository(private val ctx: Context) {
    private val client by lazy { HealthConnectClient.getOrCreate(ctx) }

    suspend fun granted(): Set<String> = client.permissionController.getGrantedPermissions()

    /** Total agregado (o Health Connect já resolve duplicidade pela prioridade de fontes). */
    suspend fun total(from: Instant, to: Instant): Long {
        val r = client.aggregate(
            AggregateRequest(setOf(StepsRecord.COUNT_TOTAL), TimeRangeFilter.between(from, to))
        )
        return r[StepsRecord.COUNT_TOTAL] ?: 0L
    }

    /** Soma bruta por origem, só para mostrar de onde vêm os passos. */
    suspend fun sources(from: Instant, to: Instant): List<SourceInfo> {
        val acc = HashMap<String, Long>()
        var token: String? = null
        do {
            val res = client.readRecords(
                ReadRecordsRequest(StepsRecord::class, TimeRangeFilter.between(from, to), pageToken = token)
            )
            for (r in res.records) {
                val n = friendly(r.metadata.dataOrigin.packageName)
                acc[n] = (acc[n] ?: 0L) + r.count
            }
            token = res.pageToken
        } while (!token.isNullOrEmpty())
        return acc.map { SourceInfo(it.key, it.value) }.sortedByDescending { it.steps }
    }

    suspend fun week(): List<Pair<LocalDate, Long>> {
        val z = ZoneId.systemDefault()
        val today = LocalDate.now(z)
        return (6 downTo 1).map { back ->
            val d = today.minusDays(back.toLong())
            d to total(d.atStartOfDay(z).toInstant(), d.plusDays(1).atStartOfDay(z).toInstant())
        }
    }
}
