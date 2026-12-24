package com.example.work

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.work.ListenableWorker
import androidx.work.testing.TestListenableWorkerBuilder
import androidx.work.workDataOf
import com.example.ai.NeonAiEngine
import com.example.model.ChatStreamState
import com.example.model.EngineUsed
import com.example.model.LabUiState
import com.example.model.NeonMembershipTier
import com.example.model.NeonPersona
import com.example.model.NeonProduct
import com.example.model.NeonShopperState
import com.example.model.RoutingMode
import com.example.model.StructuredBlueprint
import com.example.ui.NeonViewModel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class NeonAiWorkerTest {

    private lateinit var context: Context
    private val originalFactory = NeonAiWorker.runnerFactory
    private val originalCatalogProvider = NeonAiWorker.catalogProvider
    private val createdViewModels = mutableListOf<NeonViewModel>()

    private fun newTestViewModel(): NeonViewModel {
        return NeonViewModel(engine = NeonAiEngine(logWarn = { _, _ -> })).also {
            createdViewModels.add(it)
        }
    }

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        NeonBackgroundStore.clearAll(context)
        NeonBackgroundStore.setBackgroundExecutionEnabled(context, true)
    }

    @After
    fun tearDown() {
        createdViewModels.forEach { it.detachBackgroundObserver() }
        createdViewModels.clear()
        NeonAiWorker.runnerFactory = originalFactory
        NeonAiWorker.catalogProvider = originalCatalogProvider
        NeonBackgroundStore.clearAll(context)
    }

    @Test
    fun `store persists tasks toggle state and preserves active jobs on clearCompleted`() {
        NeonBackgroundStore.setBackgroundExecutionEnabled(context, false)
        assertFalse(NeonBackgroundStore.isBackgroundExecutionEnabled(context))
        NeonBackgroundStore.setBackgroundExecutionEnabled(context, true)
        assertTrue(NeonBackgroundStore.isBackgroundExecutionEnabled(context))

        val runningTask = BackgroundTaskRecord(
            id = "task-running",
            type = BackgroundTaskType.CHAT,
            prompt = "Keep streaming outside app",
            personaId = NeonPersona.ARCHITECT.id,
            routingMode = RoutingMode.AUTO_FAILOVER,
            membershipTier = NeonMembershipTier.PRO,
            status = BackgroundTaskStatus.RUNNING
        )
        val completedTask = BackgroundTaskRecord(
            id = "task-done",
            type = BackgroundTaskType.BLUEPRINT,
            prompt = "Offline blueprint",
            personaId = NeonPersona.SYNTHESIZER.id,
            routingMode = RoutingMode.AUTO_FAILOVER,
            membershipTier = NeonMembershipTier.FREE,
            status = BackgroundTaskStatus.COMPLETED,
            blueprintTitle = "Edge Grid",
            blueprintCategory = "Architecture",
            blueprintComplexity = "Balanced",
            blueprintSummary = "Durable blueprint result",
            blueprintHighlights = listOf("Zero data loss"),
            blueprintActionSteps = listOf("Sync on resume")
        )

        NeonBackgroundStore.upsertTask(context, runningTask)
        NeonBackgroundStore.upsertTask(context, completedTask)

        val loaded = NeonBackgroundStore.loadTasks(context)
        assertEquals(2, loaded.size)
        assertNotNull(loaded.first { it.id == "task-done" }.toStructuredBlueprintOrNull())

        NeonBackgroundStore.clearCompleted(context)
        val afterClear = NeonBackgroundStore.loadTasks(context)
        assertEquals(1, afterClear.size)
        assertEquals("task-running", afterClear.first().id)
    }

    @Test
    fun `worker completes chat task in background and syncs to ViewModel on resume`() = runBlocking {
        val taskId = "bg-chat-1"
        val record = BackgroundTaskRecord(
            id = taskId,
            type = BackgroundTaskType.CHAT,
            prompt = "Design an offline-resilient AI queue",
            personaId = NeonPersona.ARCHITECT.id,
            routingMode = RoutingMode.AUTO_FAILOVER,
            membershipTier = NeonMembershipTier.FREE
        )
        NeonBackgroundStore.upsertTask(context, record)

        NeonAiWorker.runnerFactory = {
            object : NeonBackgroundTaskRunner {
                override suspend fun runChat(
                    task: BackgroundTaskRecord,
                    attachedImage: android.graphics.Bitmap?,
                    onStatus: (EngineUsed, Boolean, String?) -> Unit,
                    onPartial: (String, EngineUsed, Boolean, String?) -> Unit
                ): NeonBackgroundChatResult {
                    onStatus(EngineUsed.GEMINI_4_NEON, false, null)
                    onPartial("Working...", EngineUsed.GEMINI_4_NEON, false, null)
                    return NeonBackgroundChatResult(
                        text = "Completed via WorkManager with Gemini 4 Hydrogen backup ready.",
                        engineUsed = EngineUsed.GEMINI_4_HYDROGEN,
                        fallbackTriggered = true,
                        fallbackReason = "Primary stayed 55s (Primary timeout after 55s)",
                        latencyMs = 55_400L
                    )
                }

                override suspend fun runBlueprint(task: BackgroundTaskRecord): NeonBackgroundBlueprintResult {
                    error("Unused")
                }

                override suspend fun runShopper(
                    task: BackgroundTaskRecord,
                    catalog: List<NeonProduct>
                ): NeonBackgroundShopperResult {
                    error("Unused")
                }
            }
        }

        val worker = TestListenableWorkerBuilder<NeonAiWorker>(context)
            .setInputData(workDataOf(NeonAiWorker.KEY_TASK_ID to taskId))
            .build()

        val result = worker.doWork()
        assertEquals(ListenableWorker.Result.success(), result)

        val saved = NeonBackgroundStore.getTask(context, taskId)!!
        assertEquals(BackgroundTaskStatus.COMPLETED, saved.status)
        assertEquals(EngineUsed.GEMINI_4_HYDROGEN, saved.activeEngine)
        assertTrue(saved.fallbackTriggered)
        assertEquals("Completed via WorkManager with Gemini 4 Hydrogen backup ready.", saved.resultText)

        // Simulate user returning from another app/website into a fresh ViewModel
        val vm = newTestViewModel()
        vm.attachApplicationContext(context)

        assertEquals(ChatStreamState.Idle, vm.chatStreamState.value)
        assertEquals(2, vm.messages.value.size)
        assertEquals("Design an offline-resilient AI queue", vm.messages.value[0].text)
        assertEquals(
            "Completed via WorkManager with Gemini 4 Hydrogen backup ready.",
            vm.messages.value[1].text
        )
        assertEquals(EngineUsed.GEMINI_4_HYDROGEN, vm.messages.value[1].engineUsed)
        assertEquals(1, vm.freePromptsUsed.value)
        assertEquals(1, vm.telemetryEvents.value.size)
        assertTrue(NeonBackgroundStore.getTask(context, taskId)!!.appliedToUi)
    }

    @Test
    fun `worker completes blueprint and shopper tasks and handles missing task id`() = runBlocking {
        val blueprintTaskId = "bg-lab-1"
        val shopperTaskId = "bg-shop-1"

        NeonBackgroundStore.upsertTask(
            context,
            BackgroundTaskRecord(
                id = blueprintTaskId,
                type = BackgroundTaskType.BLUEPRINT,
                prompt = "Distributed Task Queue",
                personaId = NeonPersona.SYNTHESIZER.id,
                routingMode = RoutingMode.AUTO_FAILOVER,
                membershipTier = NeonMembershipTier.PRO
            )
        )
        NeonBackgroundStore.upsertTask(
            context,
            BackgroundTaskRecord(
                id = shopperTaskId,
                type = BackgroundTaskType.SHOPPER,
                prompt = "Upgrade membership",
                personaId = NeonPersona.ARCHITECT.id,
                routingMode = RoutingMode.TURBO_BACKUP,
                membershipTier = NeonMembershipTier.PRO
            )
        )

        NeonAiWorker.runnerFactory = {
            object : NeonBackgroundTaskRunner {
                override suspend fun runChat(
                    task: BackgroundTaskRecord,
                    attachedImage: android.graphics.Bitmap?,
                    onStatus: (EngineUsed, Boolean, String?) -> Unit,
                    onPartial: (String, EngineUsed, Boolean, String?) -> Unit
                ): NeonBackgroundChatResult = error("Unused")

                override suspend fun runBlueprint(task: BackgroundTaskRecord): NeonBackgroundBlueprintResult {
                    return NeonBackgroundBlueprintResult(
                        StructuredBlueprint(
                            title = "Resilient Background Architecture",
                            category = "Architecture",
                            complexity = "Deep Stack",
                            summary = "Survives app switching and browser navigation.",
                            highlights = listOf("WorkManager Data Sync", "Persistent store"),
                            actionSteps = listOf("Enqueue work", "Sync on resume"),
                            engineUsed = EngineUsed.GEMINI_4_NEON,
                            fallbackTriggered = false,
                            fallbackReason = null,
                            latencyMs = 1200L
                        )
                    )
                }

                override suspend fun runShopper(
                    task: BackgroundTaskRecord,
                    catalog: List<NeonProduct>
                ): NeonBackgroundShopperResult {
                    return NeonBackgroundShopperResult(
                        summary = "Recommended Neon AI Member Pass.",
                        recommendedIds = listOf("membership_neon_pro"),
                        engineUsed = EngineUsed.GEMINI_4_HYDROGEN,
                        fallbackTriggered = false,
                        fallbackReason = null,
                        latencyMs = 900L
                    )
                }
            }
        }

        val missingWorker = TestListenableWorkerBuilder<NeonAiWorker>(context)
            .setInputData(workDataOf(NeonAiWorker.KEY_TASK_ID to "nonexistent"))
            .build()
        assertEquals(ListenableWorker.Result.failure(), missingWorker.doWork())

        val labWorker = TestListenableWorkerBuilder<NeonAiWorker>(context)
            .setInputData(workDataOf(NeonAiWorker.KEY_TASK_ID to blueprintTaskId))
            .build()
        assertEquals(ListenableWorker.Result.success(), labWorker.doWork())

        val shopWorker = TestListenableWorkerBuilder<NeonAiWorker>(context)
            .setInputData(workDataOf(NeonAiWorker.KEY_TASK_ID to shopperTaskId))
            .build()
        assertEquals(ListenableWorker.Result.success(), shopWorker.doWork())

        val vm = newTestViewModel()
        vm.attachApplicationContext(context)

        val labSuccess = vm.labUiState.value as LabUiState.Success
        assertEquals("Resilient Background Architecture", labSuccess.blueprint.title)

        val shopperSuccess = vm.shopperState.value as NeonShopperState.Success
        assertEquals(listOf("membership_neon_pro"), shopperSuccess.recommendedIds)
        assertEquals(EngineUsed.GEMINI_4_HYDROGEN, shopperSuccess.engineUsed)
    }

    @Test
    fun `worker failure marks task failed and surfaces error in ViewModel`() = runBlocking {
        val taskId = "bg-fail-1"
        NeonBackgroundStore.upsertTask(
            context,
            BackgroundTaskRecord(
                id = taskId,
                type = BackgroundTaskType.CHAT,
                prompt = "Test background failure",
                personaId = NeonPersona.ARCHITECT.id,
                routingMode = RoutingMode.AUTO_FAILOVER,
                membershipTier = NeonMembershipTier.FREE
            )
        )

        NeonAiWorker.runnerFactory = {
            object : NeonBackgroundTaskRunner {
                override suspend fun runChat(
                    task: BackgroundTaskRecord,
                    attachedImage: android.graphics.Bitmap?,
                    onStatus: (EngineUsed, Boolean, String?) -> Unit,
                    onPartial: (String, EngineUsed, Boolean, String?) -> Unit
                ): NeonBackgroundChatResult {
                    throw IllegalStateException("Network offline during background execution")
                }

                override suspend fun runBlueprint(task: BackgroundTaskRecord): NeonBackgroundBlueprintResult {
                    error("Unused")
                }

                override suspend fun runShopper(
                    task: BackgroundTaskRecord,
                    catalog: List<NeonProduct>
                ): NeonBackgroundShopperResult {
                    error("Unused")
                }
            }
        }

        val worker = TestListenableWorkerBuilder<NeonAiWorker>(context)
            .setInputData(workDataOf(NeonAiWorker.KEY_TASK_ID to taskId))
            .build()

        val result = worker.doWork()
        assertEquals(ListenableWorker.Result.failure(), result)

        val vm = newTestViewModel()
        vm.attachApplicationContext(context)

        val error = vm.chatStreamState.value as ChatStreamState.Error
        assertEquals("Network offline during background execution", error.message)
        assertEquals(0, vm.freePromptsUsed.value)
    }

    @Test
    fun `worker retries once on timeout cancellation then marks failed if retry also times out`() = runBlocking {
        val taskId = "bg-timeout-retry"
        NeonBackgroundStore.upsertTask(
            context,
            BackgroundTaskRecord(
                id = taskId,
                type = BackgroundTaskType.CHAT,
                prompt = "Slow prompt",
                personaId = NeonPersona.ARCHITECT.id,
                routingMode = RoutingMode.AUTO_FAILOVER,
                membershipTier = NeonMembershipTier.FREE
            )
        )

        NeonAiWorker.runnerFactory = {
            object : NeonBackgroundTaskRunner {
                override suspend fun runChat(
                    task: BackgroundTaskRecord,
                    attachedImage: android.graphics.Bitmap?,
                    onStatus: (EngineUsed, Boolean, String?) -> Unit,
                    onPartial: (String, EngineUsed, Boolean, String?) -> Unit
                ): NeonBackgroundChatResult {
                    return kotlinx.coroutines.withTimeout(5L) {
                        kotlinx.coroutines.delay(100L)
                        NeonBackgroundChatResult("never", EngineUsed.GEMINI_4_HYDROGEN, true, null, 1L)
                    }
                }

                override suspend fun runBlueprint(task: BackgroundTaskRecord): NeonBackgroundBlueprintResult =
                    error("Unused")

                override suspend fun runShopper(
                    task: BackgroundTaskRecord,
                    catalog: List<NeonProduct>
                ): NeonBackgroundShopperResult = error("Unused")
            }
        }

        val firstAttempt = TestListenableWorkerBuilder<NeonAiWorker>(context)
            .setInputData(workDataOf(NeonAiWorker.KEY_TASK_ID to taskId))
            .setRunAttemptCount(0)
            .build()
        assertEquals(ListenableWorker.Result.retry(), firstAttempt.doWork())
        assertEquals(
            BackgroundTaskStatus.QUEUED,
            NeonBackgroundStore.getTask(context, taskId)!!.status
        )

        val secondAttempt = TestListenableWorkerBuilder<NeonAiWorker>(context)
            .setInputData(workDataOf(NeonAiWorker.KEY_TASK_ID to taskId))
            .setRunAttemptCount(1)
            .build()
        assertEquals(ListenableWorker.Result.failure(), secondAttempt.doWork())
        assertEquals(
            BackgroundTaskStatus.FAILED,
            NeonBackgroundStore.getTask(context, taskId)!!.status
        )
    }
}
