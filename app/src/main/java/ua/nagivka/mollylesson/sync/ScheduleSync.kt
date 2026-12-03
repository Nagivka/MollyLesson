package ua.nagivka.mollylesson.sync

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import ua.nagivka.mollylesson.data.BilimClassClient
import ua.nagivka.mollylesson.data.BilimClassException
import ua.nagivka.mollylesson.data.ScheduleStore
import ua.nagivka.mollylesson.widget.WidgetUpdater
import java.time.LocalDate
import java.util.concurrent.TimeUnit

class ScheduleSyncWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        val store = ScheduleStore(applicationContext)
        val account = store.account() ?: return Result.success()
        return try {
            val requestedDate = LocalDate.now()
            val lessons = BilimClassClient().fetchWeek(account, requestedDate)
            store.replaceBilimClassLessons(lessons, requestedDate)
            store.markSynced()
            WidgetUpdater.update(applicationContext)
            Result.success()
        } catch (error: BilimClassException) {
            store.markSyncError(error.message ?: "Не удалось обновить расписание.")
            if (error.needsLogin || error.needsHumanVerification || !error.retryable) Result.failure() else Result.retry()
        } catch (error: Exception) {
            store.markSyncError("Не удалось обновить расписание. Повторим позже.")
            Result.retry()
        }
    }
}

object SyncScheduler {
    private const val PERIODIC_NAME = "mollylesson-periodic-sync"
    private const val NOW_NAME = "mollylesson-refresh-now"
    private val networkConstraint = Constraints.Builder()
        .setRequiredNetworkType(NetworkType.CONNECTED)
        .build()

    fun enable(context: Context) {
        val periodic = PeriodicWorkRequestBuilder<ScheduleSyncWorker>(12, TimeUnit.HOURS)
            .setConstraints(networkConstraint)
            .build()
        WorkManager.getInstance(context.applicationContext).enqueueUniquePeriodicWork(
            PERIODIC_NAME,
            ExistingPeriodicWorkPolicy.UPDATE,
            periodic,
        )
    }

    fun refreshNow(context: Context) {
        val request = OneTimeWorkRequestBuilder<ScheduleSyncWorker>()
            .setConstraints(networkConstraint)
            .build()
        WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
            NOW_NAME,
            ExistingWorkPolicy.REPLACE,
            request,
        )
    }

    fun cancel(context: Context) {
        WorkManager.getInstance(context.applicationContext).cancelUniqueWork(PERIODIC_NAME)
        WorkManager.getInstance(context.applicationContext).cancelUniqueWork(NOW_NAME)
    }
}
