package com.example.work

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.example.ai.NeonAiEngine
import com.example.firebase.configureAppCheck
import com.example.model.EngineUsed
import com.example.model.NeonMembershipTier
import com.example.model.NeonPersona
import com.example.model.NeonProduct
import com.example.model.RoutingMode
import com.example.model.StructuredBlueprint
import com.google.firebase.FirebaseApp
import com.google.firebase.ai.type.content
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import java.util.concurrent.TimeUnit

private const val TAG = "NeonAiWorker"

interface NeonBackgroundTaskRunner {
    suspend fun runChat(
        task: BackgroundTaskRecord,
        attachedImage: Bitmap?,
        onStatus: (EngineUsed, Boolean, String?) -> Unit,
        onPartial: (String, EngineUsed, Boolean, String?) -> Unit
    ): NeonBackgroundChatResult

    suspend fun runBlueprint(task: BackgroundTaskRecord): NeonBackgroundBlueprintResult

    suspend fun runShopper(
        task: BackgroundTaskRecord,
        catalog: List<NeonProduct>
    ): NeonBackgroundShopperResult
}

data class NeonBackgroundChatResult(
    val text: String,
    val engineUsed: EngineUsed,
    val fallbackTriggered: Boolean,
    val fallbackReason: String?,
    val latencyMs: Long
)

data class NeonBackgroundBlueprintResult(
    val blueprint: StructuredBlueprint
)

data class NeonBackgroundShopperResult(
    val summary: String,
    val recommendedIds: List<String>,
    val engineUsed: EngineUsed,
    val fallbackTriggered: Boolean,
    val fallbackReason: String?,
    val latencyMs: Long
)

class EngineBackedBackgroundTaskRunner(
    private val engine: NeonAiEngine = NeonAiEngine()
) : NeonBackgroundTaskRunner {

    override suspend fun runChat(
        task: BackgroundTaskRecord,
        attachedImage: Bitmap?,
        onStatus: (EngineUsed, Boolean, String?) -> Unit,
        onPartial: (String, EngineUsed, Boolean, String?) -> Unit
    ): NeonBackgroundChatResult {
        val persona = NeonPersona.entries.firstOrNull { it.id == task.personaId }
            ?: NeonPersona.ARCHITECT
        val history = task.historyTurns.map { turn ->
            content(turn.role) {
                text(turn.text)
            }
        }
        val result = engine.streamChatTurn(
            history = history,
            userText = task.prompt,
            attachedImage = attachedImage,
            persona = persona,
            routingMode = task.routingMode,
            membershipTier = task.membershipTier,
            onStatusChange = onStatus,
            onChunkText = onPartial
        )
        return NeonBackgroundChatResult(
            text = result.value,
            engineUsed = result.engineUsed,
            fallbackTriggered = result.fallbackTriggered,
            fallbackReason = result.fallbackReason,
            latencyMs = result.latencyMs
        )
    }

    override suspend fun runBlueprint(task: BackgroundTaskRecord): NeonBackgroundBlueprintResult {
        val result = engine.generateStructuredBlueprint(
            topic = task.prompt,
            routingMode = task.routingMode,
            membershipTier = task.membershipTier
        )
        return NeonBackgroundBlueprintResult(blueprint = result.value)
    }

    override suspend fun runShopper(
        task: BackgroundTaskRecord,
        catalog: List<NeonProduct>
    ): NeonBackgroundShopperResult {
        val result = engine.recommendShopItems(
            query = task.prompt,
            catalog = catalog,
            routingMode = task.routingMode
        )
        return NeonBackgroundShopperResult(
            summary = result.value.first,
            recommendedIds = result.value.second,
            engineUsed = result.engineUsed,
            fallbackTriggered = result.fallbackTriggered,
            fallbackReason = result.fallbackReason,
            latencyMs = result.latencyMs
        )
    }
}

class NeonAiWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun getForegroundInfo(): ForegroundInfo {
        val taskId = inputData.getString(KEY_TASK_ID).orEmpty()
        val task = if (taskId.isNotEmpty()) {
            NeonBackgroundStore.getTask(applicationContext, taskId)
        } else {
            null
        }
        return NeonNotificationHelper.buildForegroundInfo(
            context = applicationContext,
            taskId = taskId.ifEmpty { "neon_bg_default" },
            taskType = task?.type ?: BackgroundTaskType.CHAT,
            activeEngine = task?.activeEngine ?: EngineUsed.GEMINI_4_NEON
        )
    }

    override suspend fun doWork(): Result {
        val taskId = inputData.getString(KEY_TASK_ID) ?: return Result.failure()
        val initialTask = NeonBackgroundStore.getTask(applicationContext, taskId)
            ?: return Result.failure()

        if (initialTask.status == BackgroundTaskStatus.COMPLETED) {
            return Result.success()
        }

        ensureFirebaseReadyIfNeeded()

        try {
            setForeground(
                NeonNotificationHelper.buildForegroundInfo(
                    context = applicationContext,
                    taskId = taskId,
                    taskType = initialTask.type,
                    activeEngine = initialTask.activeEngine
                )
            )
        } catch (e: IllegalStateException) {
            Log.w(TAG, "Foreground promotion unavailable; continuing in standard WorkManager execution", e)
        }

        NeonBackgroundStore.updateTask(applicationContext, taskId) {
            it.copy(status = BackgroundTaskStatus.RUNNING, errorMessage = null)
        }

        val runner = runnerFactory(applicationContext)
        val bitmap = decodeImageFileIfPresent(initialTask.imagePath)

        return try {
            val completedRecord = when (initialTask.type) {
                BackgroundTaskType.CHAT -> executeChat(taskId, initialTask, bitmap, runner)
                BackgroundTaskType.BLUEPRINT -> executeBlueprint(taskId, initialTask, runner)
                BackgroundTaskType.SHOPPER -> executeShopper(taskId, initialTask, runner)
            }

            if (completedRecord != null && completedRecord.status == BackgroundTaskStatus.COMPLETED) {
                NeonNotificationHelper.postCompletionNotification(applicationContext, completedRecord)
                Result.success()
            } else {
                completedRecord?.let {
                    NeonNotificationHelper.postCompletionNotification(applicationContext, it)
                }
                Result.failure()
            }
        } catch (e: TimeoutCancellationException) {
            Log.w(TAG, "Background AI task timed out (attempt=${runAttemptCount + 1}): ${e.message}")
            if (runAttemptCount < 1) {
                NeonBackgroundStore.updateTask(applicationContext, taskId) {
                    it.copy(
                        status = BackgroundTaskStatus.QUEUED,
                        fallbackTriggered = true,
                        fallbackReason = "Connection timed out after failover; retrying automatically in background.",
                        errorMessage = null
                    )
                }
                return Result.retry()
            }
            val failed = NeonBackgroundStore.updateTask(applicationContext, taskId) {
                it.copy(
                    status = BackgroundTaskStatus.FAILED,
                    errorMessage = "Both Gemini 4 Neon and Gemini 4 Hydrogen timed out. Check connection and retry."
                )
            }
            if (failed != null) {
                NeonNotificationHelper.postCompletionNotification(applicationContext, failed)
            }
            deleteTempImageFile(initialTask.imagePath)
            Result.failure()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Background AI task failed", e)
            val failed = NeonBackgroundStore.updateTask(applicationContext, taskId) {
                it.copy(
                    status = BackgroundTaskStatus.FAILED,
                    errorMessage = e.localizedMessage ?: "Neon AI background task encountered an error."
                )
            }
            if (failed != null) {
                NeonNotificationHelper.postCompletionNotification(applicationContext, failed)
            }
            deleteTempImageFile(initialTask.imagePath)
            Result.failure()
        } finally {
            val latest = NeonBackgroundStore.getTask(applicationContext, taskId)
            if (latest == null ||
                latest.status == BackgroundTaskStatus.COMPLETED ||
                latest.status == BackgroundTaskStatus.FAILED
            ) {
                deleteTempImageFile(initialTask.imagePath)
            }
        }
    }

    private fun ensureFirebaseReadyIfNeeded() {
        runCatching {
            if (FirebaseApp.getApps(applicationContext).isEmpty()) {
                configureAppCheck(applicationContext, null)
            }
        }
    }

    private suspend fun executeChat(
        taskId: String,
        task: BackgroundTaskRecord,
        attachedImage: Bitmap?,
        runner: NeonBackgroundTaskRunner
    ): BackgroundTaskRecord? {
        var lastPartialPersistMs = 0L
        var latestReason: String? = null

        val result = runner.runChat(
            task = task,
            attachedImage = attachedImage,
            onStatus = { engineUsed, isFallback, reason ->
                if (isFallback && reason != null) {
                    latestReason = reason
                }
                NeonBackgroundStore.updateTask(applicationContext, taskId) { current ->
                    current.copy(
                        activeEngine = engineUsed,
                        fallbackTriggered = current.fallbackTriggered || isFallback,
                        fallbackReason = reason ?: current.fallbackReason
                    )
                }
            },
            onPartial = { partial, engineUsed, isFallback, reason ->
                val now = System.currentTimeMillis()
                if (now - lastPartialPersistMs >= 250L) {
                    lastPartialPersistMs = now
                    NeonBackgroundStore.updateTask(applicationContext, taskId) { current ->
                        current.copy(
                            partialText = partial,
                            activeEngine = engineUsed,
                            fallbackTriggered = current.fallbackTriggered || isFallback,
                            fallbackReason = reason ?: latestReason ?: current.fallbackReason
                        )
                    }
                }
            }
        )

        if (result.text.isBlank()) {
            return NeonBackgroundStore.updateTask(applicationContext, taskId) {
                it.copy(
                    status = BackgroundTaskStatus.FAILED,
                    errorMessage = "Neon AI returned an empty response."
                )
            }
        }

        return NeonBackgroundStore.updateTask(applicationContext, taskId) { current ->
            current.copy(
                status = BackgroundTaskStatus.COMPLETED,
                partialText = result.text,
                resultText = result.text,
                activeEngine = result.engineUsed,
                fallbackTriggered = result.fallbackTriggered || current.fallbackTriggered,
                fallbackReason = result.fallbackReason ?: latestReason ?: current.fallbackReason,
                latencyMs = result.latencyMs,
                errorMessage = null
            )
        }
    }

    private suspend fun executeBlueprint(
        taskId: String,
        task: BackgroundTaskRecord,
        runner: NeonBackgroundTaskRunner
    ): BackgroundTaskRecord? {
        val result = runner.runBlueprint(task)
        val bp = result.blueprint
        return NeonBackgroundStore.updateTask(applicationContext, taskId) { current ->
            current.copy(
                status = BackgroundTaskStatus.COMPLETED,
                resultText = bp.summary,
                blueprintTitle = bp.title,
                blueprintCategory = bp.category,
                blueprintComplexity = bp.complexity,
                blueprintSummary = bp.summary,
                blueprintHighlights = bp.highlights,
                blueprintActionSteps = bp.actionSteps,
                activeEngine = bp.engineUsed,
                fallbackTriggered = bp.fallbackTriggered,
                fallbackReason = bp.fallbackReason,
                latencyMs = bp.latencyMs,
                errorMessage = null
            )
        }
    }

    private suspend fun executeShopper(
        taskId: String,
        task: BackgroundTaskRecord,
        runner: NeonBackgroundTaskRunner
    ): BackgroundTaskRecord? {
        val catalog = catalogProvider()
        val result = runner.runShopper(task, catalog)
        return NeonBackgroundStore.updateTask(applicationContext, taskId) { current ->
            current.copy(
                status = BackgroundTaskStatus.COMPLETED,
                resultText = result.summary,
                recommendedIds = result.recommendedIds,
                activeEngine = result.engineUsed,
                fallbackTriggered = result.fallbackTriggered,
                fallbackReason = result.fallbackReason,
                latencyMs = result.latencyMs,
                errorMessage = null
            )
        }
    }

    private fun decodeImageFileIfPresent(path: String?): Bitmap? {
        if (path.isNullOrBlank()) return null
        val file = File(path)
        if (!file.exists()) return null
        return runCatching { BitmapFactory.decodeFile(file.absolutePath) }.getOrNull()
    }

    private fun deleteTempImageFile(path: String?) {
        if (path.isNullOrBlank()) return
        runCatching { File(path).delete() }
    }

    companion object {
        const val KEY_TASK_ID = "neon_task_id"
        private const val WORK_TAG = "neon_ai_background_work"

        @Volatile
        internal var runnerFactory: (Context) -> NeonBackgroundTaskRunner = {
            EngineBackedBackgroundTaskRunner()
        }

        @Volatile
        internal var catalogProvider: () -> List<NeonProduct> = { emptyList() }

        fun enqueueTask(
            context: Context,
            record: BackgroundTaskRecord,
            attachedBitmap: Bitmap? = null
        ): BackgroundTaskRecord {
            val savedPath = if (attachedBitmap != null) {
                writeTempBitmapToCache(context, record.id, attachedBitmap)
            } else {
                record.imagePath
            }
            val finalRecord = record.copy(imagePath = savedPath)
            NeonBackgroundStore.upsertTask(context, finalRecord)

            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()

            val request = OneTimeWorkRequestBuilder<NeonAiWorker>()
                .setInputData(workDataOf(KEY_TASK_ID to finalRecord.id))
                .setConstraints(constraints)
                .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 10, TimeUnit.SECONDS)
                .addTag(WORK_TAG)
                .build()

            WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
                "neon_task_${finalRecord.id}",
                ExistingWorkPolicy.KEEP,
                request
            )
            return finalRecord
        }

        private fun writeTempBitmapToCache(
            context: Context,
            taskId: String,
            bitmap: Bitmap
        ): String? = runCatching {
            val dir = File(context.applicationContext.cacheDir, "neon_bg_images")
            if (!dir.exists()) dir.mkdirs()
            val file = File(dir, "$taskId.jpg")
            FileOutputStream(file).use { out ->
                bitmap.compress(Bitmap.CompressFormat.JPEG, 88, out)
            }
            file.absolutePath
        }.getOrNull()

        fun newTaskId(): String = UUID.randomUUID().toString()
    }
}
