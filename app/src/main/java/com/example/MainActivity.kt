package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.ShoppingBag
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Hub
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.ShoppingBag
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.firebase.configureAppCheck
import com.example.model.StudioTab
import com.example.ui.NeonViewModel
import com.example.ui.components.NeonAuroraBackground
import com.example.ui.components.NeonTopHeader
import com.example.ui.screens.ChatStudioScreen
import com.example.ui.screens.EngineMonitorScreen
import com.example.ui.screens.NeonShopScreen
import com.example.ui.screens.PromptLabScreen
import com.example.ui.theme.CyberSurface
import com.example.ui.theme.MistSlate
import com.example.ui.theme.NeonAiTheme
import com.example.ui.theme.NeonCyan
import com.example.ui.theme.ObsidianVoid
import com.example.ui.theme.StarlightWhite
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // STEP 1: Configure App Check with launch intent before any UI or Firebase operations
        configureAppCheck(this, intent)

        // STEP 2: Enable edge-to-edge display and launch Neon AI Studio
        enableEdgeToEdge()
        setContent {
            NeonAiTheme {
                NeonAiApp()
            }
        }
    }
}

private data class NavDestination(
    val tab: StudioTab,
    val labelRes: Int,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val testTag: String
)

private val studioDestinations = listOf(
    NavDestination(
        tab = StudioTab.STUDIO,
        labelRes = R.string.tab_chat,
        selectedIcon = Icons.Filled.AutoAwesome,
        unselectedIcon = Icons.Outlined.AutoAwesome,
        testTag = "nav_tab_studio"
    ),
    NavDestination(
        tab = StudioTab.SHOP,
        labelRes = R.string.tab_shop,
        selectedIcon = Icons.Filled.ShoppingBag,
        unselectedIcon = Icons.Outlined.ShoppingBag,
        testTag = "nav_tab_shop"
    ),
    NavDestination(
        tab = StudioTab.LAB,
        labelRes = R.string.tab_lab,
        selectedIcon = Icons.Filled.Hub,
        unselectedIcon = Icons.Outlined.Hub,
        testTag = "nav_tab_lab"
    ),
    NavDestination(
        tab = StudioTab.ENGINE,
        labelRes = R.string.tab_engine,
        selectedIcon = Icons.Filled.Memory,
        unselectedIcon = Icons.Outlined.Memory,
        testTag = "nav_tab_engine"
    )
)

@Composable
fun NeonAiApp(
    viewModel: NeonViewModel = viewModel()
) {
    val selectedTab by viewModel.selectedTab.collectAsStateWithLifecycle()
    val selectedPersona by viewModel.selectedPersona.collectAsStateWithLifecycle()
    val routingMode by viewModel.routingMode.collectAsStateWithLifecycle()
    val messages by viewModel.messages.collectAsStateWithLifecycle()
    val streamState by viewModel.chatStreamState.collectAsStateWithLifecycle()
    val attachedImageUri by viewModel.attachedImageUri.collectAsStateWithLifecycle()
    val attachedBitmap by viewModel.attachedBitmap.collectAsStateWithLifecycle()
    val labPrompt by viewModel.labPrompt.collectAsStateWithLifecycle()
    val labUiState by viewModel.labUiState.collectAsStateWithLifecycle()
    val telemetryEvents by viewModel.telemetryEvents.collectAsStateWithLifecycle()
    val selectedShopCategory by viewModel.selectedShopCategory.collectAsStateWithLifecycle()
    val cartItems by viewModel.cartItems.collectAsStateWithLifecycle()
    val isCheckoutOpen by viewModel.isCheckoutOpen.collectAsStateWithLifecycle()
    val orderReceipts by viewModel.orderReceipts.collectAsStateWithLifecycle()
    val shopQuery by viewModel.shopQuery.collectAsStateWithLifecycle()
    val shopperState by viewModel.shopperState.collectAsStateWithLifecycle()

    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val copiedMessage = stringResource(R.string.copied_toast)

    // Handle system back on secondary tabs
    BackHandler(enabled = selectedTab != StudioTab.STUDIO) {
        viewModel.selectTab(StudioTab.STUDIO)
    }

    NeonAuroraBackground {
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val useRail = maxWidth >= 600.dp

            Scaffold(
                containerColor = Color.Transparent,
                contentWindowInsets = WindowInsets(0, 0, 0, 0),
                snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
                bottomBar = {
                    if (!useRail) {
                        NavigationBar(
                            containerColor = CyberSurface.copy(alpha = 0.94f),
                            tonalElevation = 0.dp,
                            modifier = Modifier.windowInsetsPadding(WindowInsets.navigationBars)
                        ) {
                            studioDestinations.forEach { dest ->
                                val selected = selectedTab == dest.tab
                                val label = stringResource(dest.labelRes)
                                NavigationBarItem(
                                    selected = selected,
                                    onClick = { viewModel.selectTab(dest.tab) },
                                    icon = {
                                        Icon(
                                            imageVector = if (selected) dest.selectedIcon else dest.unselectedIcon,
                                            contentDescription = label
                                        )
                                    },
                                    label = {
                                        Text(
                                            text = label,
                                            style = MaterialTheme.typography.labelLarge
                                        )
                                    },
                                    colors = NavigationBarItemDefaults.colors(
                                        selectedIconColor = ObsidianVoid,
                                        selectedTextColor = NeonCyan,
                                        indicatorColor = NeonCyan,
                                        unselectedIconColor = MistSlate,
                                        unselectedTextColor = MistSlate
                                    ),
                                    modifier = Modifier.testTag(dest.testTag)
                                )
                            }
                        }
                    }
                }
            ) { innerPadding ->
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                ) {
                    if (useRail) {
                        NavigationRail(
                            containerColor = CyberSurface.copy(alpha = 0.92f),
                            contentColor = StarlightWhite,
                            modifier = Modifier
                                .fillMaxHeight()
                                .statusBarsPadding()
                                .windowInsetsPadding(WindowInsets.navigationBars)
                        ) {
                            studioDestinations.forEach { dest ->
                                val selected = selectedTab == dest.tab
                                val label = stringResource(dest.labelRes)
                                NavigationRailItem(
                                    selected = selected,
                                    onClick = { viewModel.selectTab(dest.tab) },
                                    icon = {
                                        Icon(
                                            imageVector = if (selected) dest.selectedIcon else dest.unselectedIcon,
                                            contentDescription = label
                                        )
                                    },
                                    label = {
                                        Text(
                                            text = label,
                                            style = MaterialTheme.typography.labelMedium
                                        )
                                    },
                                    colors = NavigationRailItemDefaults.colors(
                                        selectedIconColor = ObsidianVoid,
                                        selectedTextColor = NeonCyan,
                                        indicatorColor = NeonCyan,
                                        unselectedIconColor = MistSlate,
                                        unselectedTextColor = MistSlate
                                    ),
                                    modifier = Modifier.testTag(dest.testTag)
                                )
                            }
                        }
                    }

                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxSize()
                            .statusBarsPadding()
                    ) {
                        NeonTopHeader(
                            routingMode = routingMode,
                            showNewChatAction = selectedTab == StudioTab.STUDIO && messages.isNotEmpty(),
                            onNewChat = { viewModel.clearChat() },
                            onOpenEngine = { viewModel.selectTab(StudioTab.ENGINE) }
                        )

                        when (selectedTab) {
                            StudioTab.STUDIO -> ChatStudioScreen(
                                messages = messages,
                                streamState = streamState,
                                selectedPersona = selectedPersona,
                                starterPrompts = viewModel.starterPrompts,
                                attachedImageUri = attachedImageUri,
                                attachedBitmap = attachedBitmap,
                                onSelectPersona = viewModel::selectPersona,
                                onLaunchStarter = viewModel::launchStarter,
                                onAttachImage = { uri -> viewModel.attachImage(context, uri) },
                                onClearImage = viewModel::clearAttachedImage,
                                onSendPrompt = { text -> viewModel.sendChatMessage(text) },
                                onRetry = viewModel::retryLastMessage,
                                onCopied = {
                                    scope.launch {
                                        snackbarHostState.showSnackbar(copiedMessage)
                                    }
                                },
                                modifier = Modifier.weight(1f)
                            )

                            StudioTab.SHOP -> NeonShopScreen(
                                catalog = viewModel.neonShopCatalog,
                                selectedCategory = selectedShopCategory,
                                cartItems = cartItems,
                                isCheckoutOpen = isCheckoutOpen,
                                orderReceipts = orderReceipts,
                                shopQuery = shopQuery,
                                shopperState = shopperState,
                                onSelectCategory = viewModel::selectShopCategory,
                                onQueryChange = viewModel::updateShopQuery,
                                onAskShopper = viewModel::askNeonShopper,
                                onAddRecommended = { ids ->
                                    viewModel.addRecommendedItemsToCart(ids)
                                    scope.launch {
                                        snackbarHostState.showSnackbar("Added Neon Shop picks to bag")
                                    }
                                },
                                onAddToCart = viewModel::addToCart,
                                onUpdateCartQuantity = viewModel::updateCartQuantity,
                                onOpenCheckout = viewModel::setCheckoutOpen,
                                onCompleteCheckout = { name, number, expiry, cvc ->
                                    viewModel.completeNeonCheckout(name, number, expiry, cvc).isValid
                                },
                                onPurchaseCompleted = { msg ->
                                    scope.launch {
                                        snackbarHostState.showSnackbar(msg)
                                    }
                                },
                                modifier = Modifier.weight(1f)
                            )

                            StudioTab.LAB -> PromptLabScreen(
                                prompt = labPrompt,
                                uiState = labUiState,
                                onPromptChange = viewModel::updateLabPrompt,
                                onGenerate = viewModel::generateBlueprint,
                                onSendToChat = viewModel::sendBlueprintToChat,
                                modifier = Modifier.weight(1f)
                            )

                            StudioTab.ENGINE -> EngineMonitorScreen(
                                routingMode = routingMode,
                                selectedPersona = selectedPersona,
                                telemetryEvents = telemetryEvents,
                                onSelectRoutingMode = viewModel::setRoutingMode,
                                onSelectPersona = viewModel::selectPersona,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }
        }
    }
}
