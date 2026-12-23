package com.infinitezerone.minibgm.feature.user

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import com.infinitezerone.minibgm.core.data.repository.TrackingFootprint
import com.infinitezerone.minibgm.core.designsystem.component.BgmCircleActionButton
import com.infinitezerone.minibgm.core.designsystem.component.BgmFloatingPageScaffold
import com.infinitezerone.minibgm.core.designsystem.component.BgmOverlayHost
import com.infinitezerone.minibgm.core.designsystem.component.BgmSnackbarHost
import com.infinitezerone.minibgm.core.designsystem.component.BgmTopAppBar
import com.infinitezerone.minibgm.core.designsystem.component.BgmTopBarMode
import com.infinitezerone.minibgm.core.designsystem.component.CollectionStatusBottomSheet
import com.infinitezerone.minibgm.core.designsystem.component.ConfirmDialogAction
import com.infinitezerone.minibgm.core.designsystem.component.ObserveAsEvents
import com.infinitezerone.minibgm.core.designsystem.component.rememberOverlayHostState
import com.infinitezerone.minibgm.core.designsystem.icon.BgmIcons
import com.infinitezerone.minibgm.core.designsystem.theme.BgmSpacing
import com.infinitezerone.minibgm.core.designsystem.theme.FeatureGate
import com.infinitezerone.minibgm.core.designsystem.theme.MiniBgmTheme
import com.infinitezerone.minibgm.core.designsystem.theme.ThemePreviews
import com.infinitezerone.minibgm.core.model.CollectionType
import com.infinitezerone.minibgm.core.model.SubjectType
import com.infinitezerone.minibgm.core.model.UserAvatar
import com.infinitezerone.minibgm.core.model.UserCollection
import com.infinitezerone.minibgm.core.model.UserProfile
import com.infinitezerone.minibgm.shared.presentation.collections.SharedUserCollectionsEvent
import com.infinitezerone.minibgm.core.navigation.SubjectDetailRoute
import com.infinitezerone.minibgm.core.navigation.launchStreamingUrl
import com.infinitezerone.minibgm.core.navigation.launchWebUrl
import com.infinitezerone.minibgm.feature.user.components.AccountManagementBottomSheet
import com.infinitezerone.minibgm.feature.user.components.AirFilterRow
import com.infinitezerone.minibgm.feature.user.components.CollectionListFooter
import com.infinitezerone.minibgm.feature.user.components.CollectionLoadingView
import com.infinitezerone.minibgm.feature.user.components.CollectionTypeTabs
import com.infinitezerone.minibgm.feature.user.components.EmptyCollectionsView
import com.infinitezerone.minibgm.feature.user.components.ErrorCollectionsView
import com.infinitezerone.minibgm.feature.user.components.SubjectFilterRow
import com.infinitezerone.minibgm.feature.user.components.TrackingStatsBand
import com.infinitezerone.minibgm.feature.user.components.UnauthenticatedLandingView
import com.infinitezerone.minibgm.feature.user.components.UserCollectionCard
import com.infinitezerone.minibgm.feature.user.components.UserProfileHero
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import org.koin.androidx.compose.koinViewModel
import com.infinitezerone.minibgm.core.designsystem.R as DesignSystemR

/**
 * 个人页四层结构（对齐主流社区 App 个人页与仓库内 `SubjectDetailScreen` 的既有范式）：
 * 身份头部 → 通栏数字带 → 吸顶分区 Tab → 当前分区内容流。
 */
@Composable
fun UserScreen(
    onSubjectClick: (SubjectDetailRoute) -> Unit = {},
    onSettingsClick: () -> Unit = {},
    onDownloadsClick: () -> Unit = {},
    onHistoryClick: () -> Unit = {},
    onLoginRequest: () -> Unit = {},
    onOpenTokenPage: (String) -> Unit = {},
    scrollToTop: Flow<Unit>? = null,
    modifier: Modifier = Modifier,
    viewModel: UserViewModel =
        koinViewModel(
            viewModelStoreOwner = (LocalContext.current as? ViewModelStoreOwner) ?: checkNotNull(LocalViewModelStoreOwner.current),
        ),
    collectionsViewModel: UserCollectionsViewModel = koinViewModel(),
    downloadViewModel: DownloadViewModel = koinViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val collectionsState by collectionsViewModel.uiState.collectAsStateWithLifecycle()
    val downloadGroups by downloadViewModel.downloadGroups.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val coroutineScope = rememberCoroutineScope()
    val context = LocalContext.current

    // 分区默认落在「在看」，进页面即可见内容，无需用户先手动切一次 Tab
    LaunchedEffect(collectionsViewModel) {
        collectionsViewModel.setInitialType(CollectionType.DOING)
    }

    // 打卡/编辑结果反馈：+1 成功给 4 秒撤销口，失败显式提示（列表非空时 state.error 不可见）
    ObserveAsEvents(collectionsViewModel.events) { event ->
        when (event) {
            is SharedUserCollectionsEvent.ProgressIncremented -> {
                val result =
                    snackbarHostState.showSnackbar(
                        message = context.getString(R.string.feature_user_progress_toast_marked, event.newEp),
                        actionLabel = context.getString(R.string.feature_user_action_undo),
                        duration = SnackbarDuration.Short,
                    )
                if (result == SnackbarResult.ActionPerformed) {
                    collectionsViewModel.undoIncrement(event.previous)
                }
            }
            SharedUserCollectionsEvent.CollectionUpdated -> {
                snackbarHostState.showSnackbar(context.getString(R.string.feature_user_collection_updated))
            }
            is SharedUserCollectionsEvent.CheckinFailed -> {
                snackbarHostState.showSnackbar(
                    event.serverMessage ?: context.getString(R.string.feature_user_checkin_failed),
                )
            }
            is SharedUserCollectionsEvent.UndoFailed -> {
                snackbarHostState.showSnackbar(
                    event.serverMessage ?: context.getString(R.string.feature_user_undo_failed),
                )
            }
            is SharedUserCollectionsEvent.UpdateFailed -> {
                snackbarHostState.showSnackbar(
                    event.serverMessage ?: context.getString(R.string.feature_user_update_failed),
                )
            }
        }
    }

    UserScreenContent(
        uiState = uiState,
        collectionsState = collectionsState,
        // 登录接管页是独立路由（见 InAppLoginRoute）：本页只负责发起，不再自持 WebView 弹窗
        onLogin = onLoginRequest,
        onLoginWithToken = { token, onResult ->
            viewModel.loginWithPersonalAccessToken(token, onResult)
        },
        onOpenTokenPage = onOpenTokenPage,
        onRefresh = {
            // 下拉刷新同时覆盖两个数据块：个人资料/收藏计数（头部与 Tab 计数）与当前分区的收藏列表
            collectionsViewModel.refresh()
            viewModel.refresh { success ->
                coroutineScope.launch {
                    if (success) {
                        snackbarHostState.showSnackbar(
                            if (uiState.isLoggedIn) {
                                context.getString(R.string.feature_user_refresh_success)
                            } else {
                                context.getString(R.string.feature_user_refresh_success_anonymous)
                            },
                        )
                    } else {
                        snackbarHostState.showSnackbar(context.getString(R.string.feature_user_refresh_failed))
                    }
                }
            }
        },
        onRetryCollections = collectionsViewModel::retry,
        onSettingsClick = onSettingsClick,
        onDownloadsClick = onDownloadsClick,
        onHistoryClick = onHistoryClick,
        downloadGroups = downloadGroups,
        onSwitchAccount = viewModel::switchAccount,
        onLogoutAccount = viewModel::logout,
        onLogoutAll = viewModel::logoutAll,
        onSelectCollectionType = collectionsViewModel::selectType,
        onSelectSubjectFilter = collectionsViewModel::selectSubjectFilter,
        onSelectAirFilter = collectionsViewModel::selectAirFilter,
        onToggleBinge = collectionsViewModel::toggleBingeSubject,
        onLoadMore = collectionsViewModel::loadMore,
        onIncrementProgress = collectionsViewModel::incrementEpisodeProgress,
        onUpdateCollection = collectionsViewModel::updateCollection,
        onSubjectClick = onSubjectClick,
        scrollToTop = scrollToTop,
        snackbarHostState = snackbarHostState,
        modifier = modifier,
    )
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun UserScreenContent(
    uiState: UserUiState,
    collectionsState: UserCollectionsUiState,
    onLogin: () -> Unit,
    onLoginWithToken: (String, (Boolean, String?) -> Unit) -> Unit = { _, _ -> },
    onOpenTokenPage: (String) -> Unit = {},
    onRefresh: () -> Unit,
    onRetryCollections: () -> Unit = {},
    onSettingsClick: () -> Unit,
    onDownloadsClick: () -> Unit = {},
    onHistoryClick: () -> Unit = {},
    downloadGroups: List<com.infinitezerone.minibgm.core.model.SubjectDownloadGroup> = emptyList(),
    onSwitchAccount: (Long) -> Unit,
    onLogoutAccount: (Long) -> Unit,
    onLogoutAll: () -> Unit,
    onSelectCollectionType: (CollectionType) -> Unit,
    onSelectSubjectFilter: (CollectionSubjectFilter) -> Unit,
    onSelectAirFilter: (CollectionAirFilter) -> Unit = {},
    onToggleBinge: (Long) -> Unit = {},
    onLoadMore: (CollectionType) -> Unit,
    onIncrementProgress: (UserCollection) -> Unit,
    onUpdateCollection: (
        collection: UserCollection,
        type: CollectionType,
        rate: Int?,
        comment: String?,
        private: Boolean,
        epStatus: Int?,
        tags: List<String>?,
    ) -> Unit,
    onSubjectClick: (SubjectDetailRoute) -> Unit,
    scrollToTop: Flow<Unit>? = null,
    snackbarHostState: SnackbarHostState,
    modifier: Modifier = Modifier,
) {
    var showAccountSheet by remember { mutableStateOf(false) }
    var selectedCollectionForSources by remember { mutableStateOf<UserCollection?>(null) }
    var collectionToEdit by remember { mutableStateOf<UserCollection?>(null) }
    val overlayHostState = rememberOverlayHostState()
    val context = LocalContext.current

    val listState = rememberLazyListState()
    val coroutineScope = rememberCoroutineScope()

    if (scrollToTop != null) {
        ObserveAsEvents(scrollToTop) {
            listState.animateScrollToItem(0)
        }
    }

    // 触底加载：滑动到列表末尾（倒数第 3 项以内）且有更多数据时自动增量加载
    val activeType = collectionsState.selectedType
    val activeHasMore = collectionsState.hasMoreByType[activeType] ?: false
    LaunchedEffect(listState, activeType, activeHasMore, collectionsState.loadingMoreTypes) {
        if (!activeHasMore) return@LaunchedEffect
        snapshotFlow {
            val layoutInfo = listState.layoutInfo
            val lastVisibleIndex = layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            layoutInfo.totalItemsCount > 0 && lastVisibleIndex >= layoutInfo.totalItemsCount - 3
        }.distinctUntilChanged().collect { shouldLoadMore ->
            val loadingMore = collectionsState.loadingMoreTypes.contains(collectionsState.selectedType)
            if (shouldLoadMore && !loadingMore) {
                onLoadMore(collectionsState.selectedType)
            }
        }
    }

    val statusBarTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val topChromeHeight = statusBarTop + BgmSpacing.TopBar.height

    BgmFloatingPageScaffold(
        topBarMode = BgmTopBarMode.Immersive,
        topBar = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                BgmTopAppBar(
                    mode = BgmTopBarMode.Immersive,
                    contentMaxWidth = 1200.dp,
                    title = {
                        Text(text = stringResource(R.string.feature_user_title_home))
                    },
                    actions = {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            FeatureGate(capability = { it.isInternalPlayerEnabled }) {
                                BgmCircleActionButton(
                                    onClick = onHistoryClick,
                                    icon = BgmIcons.History,
                                    contentDescription = stringResource(R.string.feature_user_history_title),
                                )
                            }

                            val activeDownloadCount = downloadGroups.sumOf { it.downloadingCount }
                            if (activeDownloadCount > 0) {
                                BadgedBox(
                                    badge = {
                                        Badge {
                                            Text(text = "$activeDownloadCount")
                                        }
                                    },
                                ) {
                                    BgmCircleActionButton(
                                        onClick = onDownloadsClick,
                                        icon = BgmIcons.Download,
                                        contentDescription = stringResource(R.string.feature_user_downloads_title),
                                    )
                                }
                            } else {
                                BgmCircleActionButton(
                                    onClick = onDownloadsClick,
                                    icon = BgmIcons.Download,
                                    contentDescription = stringResource(R.string.feature_user_downloads_title),
                                )
                            }

                            if (uiState.isLoggedIn) {
                                if (uiState.savedAccounts.size > 1) {
                                    BadgedBox(
                                        badge = {
                                            Badge {
                                                Text(text = "${uiState.savedAccounts.size}")
                                            }
                                        },
                                    ) {
                                        BgmCircleActionButton(
                                            onClick = { showAccountSheet = true },
                                            icon = BgmIcons.ManageAccounts,
                                            contentDescription = stringResource(R.string.feature_user_account_management),
                                        )
                                    }
                                } else {
                                    BgmCircleActionButton(
                                        onClick = { showAccountSheet = true },
                                        icon = BgmIcons.ManageAccounts,
                                        contentDescription = stringResource(R.string.feature_user_account_management),
                                    )
                                }
                            }

                            BgmCircleActionButton(
                                onClick = onSettingsClick,
                                icon = BgmIcons.SettingsBorder,
                                contentDescription = stringResource(R.string.feature_user_title_settings),
                            )
                        }
                    },
                )

                val isPageLoading =
                    collectionsState.isLoading ||
                        uiState.isCountsLoading ||
                        uiState.isAuthenticating
                AnimatedVisibility(
                    visible = isPageLoading,
                    enter = fadeIn(),
                    exit = fadeOut(),
                ) {
                    LinearProgressIndicator(
                        modifier =
                            Modifier
                                .widthIn(max = 1200.dp)
                                .fillMaxWidth()
                                .height(2.dp),
                        color = MaterialTheme.colorScheme.primary,
                        trackColor = Color.Transparent,
                    )
                }
            }
        },
        snackbarHost = {
            BgmSnackbarHost(
                hostState = snackbarHostState,
                isTopLevel = true,
            )
        },
        modifier = modifier,
    ) {
        PullToRefreshBox(
            isRefreshing = uiState.isRefreshing || collectionsState.isRefreshing,
            onRefresh = onRefresh,
            modifier = Modifier.fillMaxSize(),
        ) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                when {
                    uiState.isLoading || (uiState.isLoggedIn && uiState.activeProfile == null) -> {
                        // 首帧加载态 / 登录已建立但资料拉取中：沉浸式骨架屏，平滑过渡，杜绝未决会话前抢先闪烁未登录引导卡片
                        UserScreenSkeleton(
                            modifier =
                                Modifier
                                    .widthIn(max = 1200.dp)
                                    .fillMaxSize()
                                    .padding(top = topChromeHeight),
                        )
                    }

                    !uiState.isLoggedIn -> {
                        // 未登录状态：聚焦登录动作，宽屏下不再把按钮拉成通栏色带
                        UnauthenticatedLandingView(
                            onLogin = onLogin,
                            onLoginWithToken = onLoginWithToken,
                            onOpenTokenPage = onOpenTokenPage,
                            isAuthenticating = uiState.isAuthenticating,
                            modifier =
                                Modifier
                                    .widthIn(max = 560.dp)
                                    .fillMaxSize()
                                    .padding(top = topChromeHeight),
                        )
                    }

                    else -> {
                        // 筛选只在"有列表可筛"时有意义：错误态与空态下摆着 5 个胶囊，点了什么都不会发生。
                        // 加载中仍然显示，是为了避开"加载完才冒出来"的跳版。
                        val filterType = collectionsState.selectedType
                        val filterIsLoading =
                            collectionsState.loadingTypes.contains(filterType) ||
                                (
                                    collectionsState.isLoading &&
                                        !collectionsState.collectionsByType.containsKey(filterType)
                                )
                        val hasFilterableList =
                            collectionsState.collectionsByType[filterType].orEmpty().isNotEmpty()

                        LazyColumn(
                            state = listState,
                            modifier = Modifier.widthIn(max = 1200.dp).fillMaxSize(),
                            contentPadding = PaddingValues(top = topChromeHeight + 4.dp, bottom = 96.dp),
                        ) {
                            // 1. 沉浸式身份头部
                            item(key = "profile_hero") {
                                UserProfileHero(
                                    profile = uiState.activeProfile,
                                    savedAccountsCount = uiState.savedAccounts.size,
                                    onManageAccountsClick = { showAccountSheet = true },
                                )
                            }

                            // 2. 通栏数字带：在看集数 / 本月打卡（本地聚合，Tab 计数之外的第二视角）
                            item(key = "tracking_stats_band") {
                                TrackingStatsBand(footprint = uiState.trackingFootprint)
                            }

                            // 3. 吸顶分类 Tab（带数字标签，一触即达且吸顶）：在看 / 想看 / 看过 / 搁置 / 抛弃
                            stickyHeader(key = "collection_type_tabs") {
                                CollectionTypeTabs(
                                    selectedType = collectionsState.selectedType,
                                    counts = uiState.collectionCounts,
                                    onSelectType = onSelectCollectionType,
                                )
                            }

                            // 4. 条目类别与连载/囤番多维状态筛选
                            if (filterIsLoading || hasFilterableList) {
                                item(key = "subject_filter") {
                                    SubjectFilterRow(
                                        selectedFilter = collectionsState.selectedSubjectFilter,
                                        onSelectFilter = onSelectSubjectFilter,
                                    )
                                }

                                if (collectionsState.selectedSubjectFilter == CollectionSubjectFilter.ALL ||
                                    collectionsState.selectedSubjectFilter == CollectionSubjectFilter.ANIME
                                ) {
                                    item(key = "air_filter") {
                                        AirFilterRow(
                                            selectedFilter = collectionsState.selectedAirFilter,
                                            onSelectFilter = onSelectAirFilter,
                                        )
                                    }
                                }
                            }

                            // 5. 追番收藏列表（直接呈现，首屏即可见）
                            collectionSection(
                                state = collectionsState,
                                onSubjectClick = onSubjectClick,
                                onIncrementProgress = onIncrementProgress,
                                onEditCollection = { collectionToEdit = it },
                                onPlayClick = { selectedCollectionForSources = it },
                                onToggleBinge = onToggleBinge,
                                onRefresh = onRefresh,
                                onRetry = onRetryCollections,
                                onLoadMore = onLoadMore,
                            )
                        }
                    }
                }
            }
        }
    }

    if (showAccountSheet) {
        AccountManagementBottomSheet(
            accounts = uiState.savedAccounts,
            activeProfile = uiState.activeProfile,
            onDismiss = { showAccountSheet = false },
            onSwitchAccount = { userId ->
                onSwitchAccount(userId)
                showAccountSheet = false
            },
            onLogoutAccountClick = { profile ->
                coroutineScope.launch {
                    val confirmed =
                        overlayHostState.await(
                            ConfirmDialogAction(
                                title = context.getString(R.string.feature_user_logout_current_title),
                                message =
                                    context.getString(
                                        R.string.feature_user_logout_confirm_named,
                                        profile.displayName,
                                        profile.username,
                                    ),
                                confirmText = context.getString(R.string.feature_user_logout_account_action),
                                isDestructive = true,
                            ),
                        )
                    if (confirmed) {
                        onLogoutAccount(profile.id)
                    }
                }
            },
            onAddAccountClick = {
                showAccountSheet = false
                onLogin()
            },
            onLogoutAllClick = {
                coroutineScope.launch {
                    val confirmed =
                        overlayHostState.await(
                            ConfirmDialogAction(
                                title = context.getString(R.string.feature_user_logout_all_title),
                                message =
                                    context.getString(
                                        R.string.feature_user_logout_all_confirm,
                                        uiState.savedAccounts.size,
                                    ),
                                confirmText = context.getString(R.string.feature_user_logout_all_title),
                                isDestructive = true,
                            ),
                        )
                    if (confirmed) {
                        onLogoutAll()
                        showAccountSheet = false
                    }
                }
            },
        )
    }

    BgmOverlayHost(hostState = overlayHostState) {
        confirmDialog()
    }

    collectionToEdit?.let { toEdit ->
        CollectionStatusBottomSheet(
            currentCollection = toEdit,
            subjectType = SubjectType.fromValue(toEdit.subjectType),
            totalEpisodes = toEdit.subject?.totalEpisodes?.takeIf { it > 0 } ?: toEdit.subject?.eps ?: 0,
            onDismiss = { collectionToEdit = null },
            onSave = { type, rate, comment, private, epStatus, tags ->
                onUpdateCollection(toEdit, type, rate, comment, private, epStatus, tags)
            },
        )
    }

    selectedCollectionForSources?.let { col ->
        val isBinge = collectionsState.bingeSubjectIds.contains(col.subjectId)
        UserCollectionSourcesBottomSheet(
            collection = col,
            isBinge = isBinge,
            onToggleBinge = { onToggleBinge(col.subjectId) },
            onDismissRequest = { selectedCollectionForSources = null },
            onOpenUrl = { url ->
                context.launchStreamingUrl(
                    url = url,
                    onAppNotInstalled = { appName, webUrl ->
                        coroutineScope.launch {
                            val confirmed =
                                overlayHostState.await(
                                    ConfirmDialogAction(
                                        title = context.getString(R.string.feature_user_app_not_installed_title, appName),
                                        message = context.getString(R.string.feature_user_app_not_installed_message, appName),
                                        confirmText = context.getString(DesignSystemR.string.core_designsystem_action_open_browser),
                                    ),
                                )
                            if (confirmed) {
                                context.launchWebUrl(webUrl)
                            }
                        }
                    },
                )
            },
            onSubjectClick = { route ->
                selectedCollectionForSources = null
                onSubjectClick(route)
            },
        )
    }
}

/**
 * 第四层：当前分区的收藏内容流。
 *
 * 数据由 [UserCollectionsViewModel] 按分区懒加载（进入分区才发 1 次请求），
 * 因此这里只负责把已加载状态映射成列表项，不做任何请求编排。
 */
private fun LazyListScope.collectionSection(
    state: UserCollectionsUiState,
    onSubjectClick: (SubjectDetailRoute) -> Unit,
    onIncrementProgress: (UserCollection) -> Unit,
    onEditCollection: (UserCollection) -> Unit,
    onPlayClick: (UserCollection) -> Unit,
    onToggleBinge: (Long) -> Unit,
    onRefresh: () -> Unit,
    onRetry: () -> Unit,
    onLoadMore: (CollectionType) -> Unit,
) {
    val type = state.selectedType
    val collections = state.visibleCollections
    val rawCollections = state.collectionsByType[type].orEmpty()
    val isLoaded = state.collectionsByType.containsKey(type)
    val isLoading = state.loadingTypes.contains(type) || (state.isLoading && !isLoaded)
    val errorMessage = state.errorByType[type] ?: state.error
    val isLoadingMore = state.loadingMoreTypes.contains(type)
    val hasMore = state.hasMoreByType[type] ?: false

    when {
        isLoading && !isLoaded -> {
            item(key = "collection_loading") {
                CollectionLoadingView(modifier = Modifier.padding(top = 4.dp))
            }
        }

        errorMessage != null && rawCollections.isEmpty() -> {
            item(key = "collection_error") {
                ErrorCollectionsView(
                    errorMessage = errorMessage,
                    onRetry = onRetry,
                )
            }
        }

        isLoaded && collections.isEmpty() -> {
            item(key = "collection_empty") {
                val emptyMsg =
                    if (rawCollections.isNotEmpty() && state.selectedAirFilter != CollectionAirFilter.ALL) {
                        stringResource(
                            R.string.feature_user_empty_filtered,
                            stringResource(state.selectedAirFilter.labelRes),
                        )
                    } else {
                        stringResource(R.string.feature_user_empty_category)
                    }
                EmptyCollectionsView(message = emptyMsg, onRefresh = onRefresh)
            }
        }

        else -> {
            items(
                items = collections,
                key = { "collection_${it.subjectId}" },
            ) { item ->
                UserCollectionCard(
                    collection = item,
                    isUpdating = state.updatingSubjectIds.contains(item.subjectId),
                    isBinge = state.bingeSubjectIds.contains(item.subjectId),
                    onSubjectClick = onSubjectClick,
                    onIncrementProgress = { onIncrementProgress(item) },
                    onEditCollection = { onEditCollection(item) },
                    onPlayClick = { onPlayClick(item) },
                    onToggleBinge = { onToggleBinge(item.subjectId) },
                    modifier =
                        Modifier.padding(
                            start = 16.dp,
                            end = 16.dp,
                            top = 6.dp,
                            bottom = 6.dp,
                        ),
                )
            }

            item(key = "collection_footer") {
                CollectionListFooter(
                    isLoadingMore = isLoadingMore,
                    hasMore = hasMore,
                    loadedCount = collections.size,
                )
            }
        }
    }
}

// ---------------- Previews ----------------

private val previewProfile1 =
    UserProfile(
        id = 123456L,
        username = "bgm_master",
        nickname = "零一",
        userGroup = 1,
        avatar = UserAvatar(large = "", medium = "", small = ""),
        sign = "探索二次元与科技的边界",
    )

private val previewCollections =
    listOf(
        UserCollection(
            userId = 123456L,
            subjectId = 1001L,
            subjectType = 2,
            rate = 8,
            type = CollectionType.DOING.value,
            comment = "分镜稳，节奏舒服。",
            epStatus = 7,
            volStatus = 0,
            updatedAt = "2026-09-26T14:30:00Z",
        ),
        UserCollection(
            userId = 123456L,
            subjectId = 1002L,
            subjectType = 2,
            rate = 0,
            type = CollectionType.DOING.value,
            comment = "",
            epStatus = 3,
            volStatus = 0,
            updatedAt = "2026-09-25T10:00:00Z",
        ),
    )

private fun previewCollectionsState() =
    UserCollectionsUiState(
        isLoggedIn = true,
        activeProfile = previewProfile1,
        selectedType = CollectionType.DOING,
        collectionsByType = mapOf(CollectionType.DOING to previewCollections),
    )

private fun previewUserState() =
    UserUiState(
        isLoggedIn = true,
        activeProfile = previewProfile1,
        savedAccounts = listOf(previewProfile1),
        collectionCounts =
            mapOf(
                CollectionType.DOING to 8,
                CollectionType.WISH to 24,
                CollectionType.COLLECT to 142,
                CollectionType.ON_HOLD to 3,
                CollectionType.DROPPED to 1,
            ),
        trackingFootprint =
            TrackingFootprint(
                watchingCount = 8,
                episodesWatched = 96,
                monthActiveCount = 3,
                lastActiveAtIso = "2026-09-26T14:30:00Z",
            ),
    )

@ThemePreviews
@Composable
private fun UserScreenLoadingPreview() {
    MiniBgmTheme {
        UserScreenContent(
            uiState = UserUiState(isLoading = true),
            collectionsState = UserCollectionsUiState(),
            onLogin = {},
            onRefresh = {},
            onSettingsClick = {},
            onSwitchAccount = {},
            onLogoutAccount = {},
            onLogoutAll = {},
            onSelectCollectionType = {},
            onSelectSubjectFilter = {},
            onLoadMore = {},
            onIncrementProgress = {},
            onUpdateCollection = { _, _, _, _, _, _, _ -> },
            onSubjectClick = {},
            snackbarHostState = remember { SnackbarHostState() },
        )
    }
}

@ThemePreviews
@Composable
private fun UserScreenUnauthenticatedPreview() {
    MiniBgmTheme {
        UserScreenContent(
            uiState = UserUiState(isLoggedIn = false),
            collectionsState = UserCollectionsUiState(),
            onLogin = {},
            onRefresh = {},
            onSettingsClick = {},
            onSwitchAccount = {},
            onLogoutAccount = {},
            onLogoutAll = {},
            onSelectCollectionType = {},
            onSelectSubjectFilter = {},
            onLoadMore = {},
            onIncrementProgress = {},
            onUpdateCollection = { _, _, _, _, _, _, _ -> },
            onSubjectClick = {},
            snackbarHostState = remember { SnackbarHostState() },
        )
    }
}

@ThemePreviews
@Composable
private fun UserScreenLoggedInPreview() {
    MiniBgmTheme {
        UserScreenContent(
            uiState = previewUserState(),
            collectionsState = previewCollectionsState(),
            onLogin = {},
            onRefresh = {},
            onSettingsClick = {},
            onSwitchAccount = {},
            onLogoutAccount = {},
            onLogoutAll = {},
            onSelectCollectionType = {},
            onSelectSubjectFilter = {},
            onLoadMore = {},
            onIncrementProgress = {},
            onUpdateCollection = { _, _, _, _, _, _, _ -> },
            onSubjectClick = {},
            snackbarHostState = remember { SnackbarHostState() },
        )
    }
}
