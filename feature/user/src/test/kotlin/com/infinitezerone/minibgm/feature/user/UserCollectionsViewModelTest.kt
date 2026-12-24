package com.infinitezerone.minibgm.feature.user

import com.infinitezerone.minibgm.core.common.AppResult
import com.infinitezerone.minibgm.core.model.CollectionType
import com.infinitezerone.minibgm.core.testing.data.sampleSubject
import com.infinitezerone.minibgm.core.testing.data.sampleUserCollection
import com.infinitezerone.minibgm.core.testing.data.sampleUserProfile
import com.infinitezerone.minibgm.core.testing.repository.FakeAuthRepository
import com.infinitezerone.minibgm.core.testing.repository.FakeCollectionRepository
import com.infinitezerone.minibgm.core.testing.util.MainDispatcherRule
import com.infinitezerone.minibgm.shared.presentation.collections.SharedUserCollectionsEvent
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class UserCollectionsViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private fun createViewModel(
        authRepo: FakeAuthRepository =
            FakeAuthRepository(
                initialLoggedIn = true,
                initialProfile = sampleUserProfile,
            ),
        collectionRepo: FakeCollectionRepository = FakeCollectionRepository(),
    ): Pair<UserCollectionsViewModel, FakeCollectionRepository> {
        val viewModel =
            UserCollectionsViewModel(
                collectionRepository = collectionRepo,
                authRepository = authRepo,
            )
        return viewModel to collectionRepo
    }

    @Test
    fun initialState_notLoggedIn_setsLoginErrorMessage() =
        runTest {
            val authRepo = FakeAuthRepository(initialLoggedIn = false)
            val (viewModel, _) = createViewModel(authRepo = authRepo)

            viewModel.setInitialType(CollectionType.DOING)

            val state = viewModel.uiState.first { it.error != null }
            assertFalse(state.isLoggedIn)
            assertEquals("请先登录 Bangumi 账号", state.error)
            assertTrue(state.collections.isEmpty())
        }

    @Test
    fun setInitialType_loadsCollectionsForActiveUser() =
        runTest {
            val collectionRepo = FakeCollectionRepository()
            collectionRepo.sendCollection(sampleUserCollection)
            val (viewModel, _) = createViewModel(collectionRepo = collectionRepo)

            viewModel.setInitialType(CollectionType.DOING)

            val state = viewModel.uiState.first { it.collections.isNotEmpty() }
            assertTrue(state.isLoggedIn)
            assertEquals(CollectionType.DOING, state.selectedType)
            assertEquals(1, state.collections.size)
            assertEquals(sampleSubject.id, state.collections.first().subjectId)
            assertEquals(12, state.collections.first().epStatus)
            assertEquals(1, collectionRepo.fetchUserCollectionsCallCount)
        }

    @Test
    fun selectType_updatesStateAndFetchesCollections() =
        runTest {
            val collectionRepo = FakeCollectionRepository()
            val wishCollection = sampleUserCollection.copy(subjectId = 2002L, type = CollectionType.WISH.value)
            collectionRepo.sendCollection(sampleUserCollection)
            collectionRepo.sendCollection(wishCollection)
            val (viewModel, _) = createViewModel(collectionRepo = collectionRepo)

            viewModel.setInitialType(CollectionType.DOING)
            val doingState = viewModel.uiState.first { it.collections.isNotEmpty() }
            assertEquals(1, doingState.collections.size)
            assertEquals(sampleUserCollection.subjectId, doingState.collections.first().subjectId)

            viewModel.selectType(CollectionType.WISH)
            val wishState =
                viewModel.uiState.first {
                    it.selectedType == CollectionType.WISH &&
                        it.collections.any { c -> c.subjectId == 2002L }
                }
            assertEquals(CollectionType.WISH, wishState.selectedType)
            assertEquals(1, wishState.collections.size)
            assertEquals(2002L, wishState.collections.first().subjectId)
            assertEquals(2, collectionRepo.fetchUserCollectionsCallCount)
        }

    @Test
    fun selectSubjectFilter_updatesFilterAndFetches() =
        runTest {
            val collectionRepo = FakeCollectionRepository()
            val bookCollection = sampleUserCollection.copy(subjectId = 3003L, subjectType = 1)
            collectionRepo.sendCollection(sampleUserCollection) // subjectType = 2 (anime)
            collectionRepo.sendCollection(bookCollection) // subjectType = 1 (book)
            val (viewModel, _) = createViewModel(collectionRepo = collectionRepo)

            viewModel.setInitialType(CollectionType.DOING)
            viewModel.selectSubjectFilter(CollectionSubjectFilter.BOOK)

            val state =
                viewModel.uiState.first {
                    it.selectedSubjectFilter == CollectionSubjectFilter.BOOK &&
                        it.collections.any { c -> c.subjectId == 3003L }
                }
            assertEquals(CollectionSubjectFilter.BOOK, state.selectedSubjectFilter)
            assertEquals(1, state.collections.size)
            assertEquals(3003L, state.collections.first().subjectId)
        }

    @Test
    fun refresh_reloadsCollections() =
        runTest {
            val collectionRepo = FakeCollectionRepository()
            collectionRepo.sendCollection(sampleUserCollection)
            val (viewModel, _) = createViewModel(collectionRepo = collectionRepo)

            viewModel.setInitialType(CollectionType.DOING)
            viewModel.uiState.first { it.collections.isNotEmpty() }
            assertEquals(1, collectionRepo.fetchUserCollectionsCallCount)

            viewModel.refresh()
            viewModel.uiState.first { !it.isRefreshing }
            assertEquals(2, collectionRepo.fetchUserCollectionsCallCount)
        }

    @Test
    fun fetchError_updatesErrorMessage() =
        runTest {
            val collectionRepo = FakeCollectionRepository()
            collectionRepo.fetchUserCollectionsResult = AppResult.Error(Exception("网络超时"), "获取用户收藏失败：网络超时")
            val (viewModel, _) = createViewModel(collectionRepo = collectionRepo)

            viewModel.setInitialType(CollectionType.DOING)

            val state = viewModel.uiState.first { it.error != null }
            assertNotNull(state.error)
            assertTrue(state.error!!.contains("网络超时"))
        }

    @Test
    fun incrementEpisodeProgress_optimisticallyUpdatesAndCallsRepository() =
        runTest {
            val collectionRepo = FakeCollectionRepository()
            collectionRepo.sendCollection(sampleUserCollection)
            val (viewModel, _) = createViewModel(collectionRepo = collectionRepo)

            viewModel.setInitialType(CollectionType.DOING)
            val initial = viewModel.uiState.first { it.collections.isNotEmpty() }
            assertEquals(12, initial.collections.first().epStatus)

            viewModel.incrementEpisodeProgress(sampleUserCollection)

            val updated = viewModel.uiState.first { it.collections.firstOrNull()?.epStatus == 13 }
            assertEquals(13, updated.collections.first().epStatus)
            assertEquals(1, collectionRepo.updateEpisodeCallCount)
        }

    @Test
    fun selectType_isolatesTabsAndDoesNotLeakPreviousTabContent() =
        runTest {
            val collectionRepo = FakeCollectionRepository()
            val wishCollection = sampleUserCollection.copy(subjectId = 2002L, type = CollectionType.WISH.value)
            collectionRepo.sendCollection(sampleUserCollection)
            collectionRepo.sendCollection(wishCollection)
            val (viewModel, _) = createViewModel(collectionRepo = collectionRepo)

            viewModel.setInitialType(CollectionType.DOING)
            val doingState = viewModel.uiState.first { it.collections.isNotEmpty() }
            assertEquals(1, doingState.collections.size)
            assertEquals(sampleUserCollection.subjectId, doingState.collections.first().subjectId)

            // 切换到尚未加载过的 WISH
            viewModel.selectType(CollectionType.WISH)

            // 验证 WISH 的数据隔离，并成功加载对应数据
            val wishState =
                viewModel.uiState.first {
                    it.selectedType == CollectionType.WISH &&
                        it.collections.any { c -> c.subjectId == 2002L }
                }
            assertEquals(1, wishState.collections.size)
            assertEquals(2002L, wishState.collections.first().subjectId)

            // 切回已缓存的 DOING，应立即命中本地缓存，无需重新拉取网络
            viewModel.selectType(CollectionType.DOING)
            val cachedDoingState = viewModel.uiState.value
            assertEquals(CollectionType.DOING, cachedDoingState.selectedType)
            assertEquals(1, cachedDoingState.collections.size)
            assertEquals(sampleUserCollection.subjectId, cachedDoingState.collections.first().subjectId)
            assertEquals(2, collectionRepo.fetchUserCollectionsCallCount)
        }

    @Test
    fun setInitialType_whenCalledAgainOnRotation_doesNotResetSelectedType() =
        runTest {
            val collectionRepo = FakeCollectionRepository()
            collectionRepo.sendCollection(sampleUserCollection)
            val (viewModel, _) = createViewModel(collectionRepo = collectionRepo)

            viewModel.setInitialType(CollectionType.DOING)
            viewModel.uiState.first { it.collections.isNotEmpty() }
            assertEquals(CollectionType.DOING, viewModel.uiState.value.selectedType)

            // 用户手动切换到 WISH
            viewModel.selectType(CollectionType.WISH)
            assertEquals(CollectionType.WISH, viewModel.uiState.value.selectedType)

            // 模拟屏幕旋转，界面重新传入 initialType
            viewModel.setInitialType(CollectionType.DOING)
            // 选中的 Tab 必须保持在 WISH，不被踢回 DOING
            assertEquals(CollectionType.WISH, viewModel.uiState.value.selectedType)
        }

    @Test
    fun loadMore_appendsNewCollectionsAndUpdatesPaginationState() =
        runTest {
            val collectionRepo = FakeCollectionRepository()
            val collections =
                (1L..60L).map { id ->
                    sampleUserCollection.copy(subjectId = id, type = CollectionType.DOING.value)
                }
            collections.forEach { collectionRepo.sendCollection(it) }

            val (viewModel, _) = createViewModel(collectionRepo = collectionRepo)

            viewModel.setInitialType(CollectionType.DOING)

            val initial = viewModel.uiState.first { it.collections.size == 50 }
            assertEquals(50, initial.collections.size)
            assertTrue(initial.currentTabHasMore)
            assertFalse(initial.isCurrentTabLoadingMore)
            assertEquals(1, collectionRepo.fetchUserCollectionsCallCount)

            viewModel.loadMore(CollectionType.DOING)

            val loaded = viewModel.uiState.first { it.collections.size == 60 }
            assertEquals(60, loaded.collections.size)
            assertFalse(loaded.currentTabHasMore)
            assertFalse(loaded.isCurrentTabLoadingMore)
            assertEquals(2, collectionRepo.fetchUserCollectionsCallCount)
        }

    @Test
    fun loadMore_whenHasMoreIsFalse_doesNotTriggerFetch() =
        runTest {
            val collectionRepo = FakeCollectionRepository()
            collectionRepo.sendCollection(sampleUserCollection)
            val (viewModel, _) = createViewModel(collectionRepo = collectionRepo)

            viewModel.setInitialType(CollectionType.DOING)
            val initial = viewModel.uiState.first { it.collections.isNotEmpty() }
            assertEquals(1, initial.collections.size)
            assertFalse(initial.currentTabHasMore)
            assertEquals(1, collectionRepo.fetchUserCollectionsCallCount)

            viewModel.loadMore(CollectionType.DOING)
            assertEquals(1, collectionRepo.fetchUserCollectionsCallCount)
        }

    @Test
    fun loginAfterUnauthenticated_triggersReloadAndClearsError() =
        runTest {
            val authRepo = FakeAuthRepository(initialLoggedIn = false, initialProfile = null)
            val collectionRepo = FakeCollectionRepository()
            collectionRepo.sendCollection(sampleUserCollection)
            val (viewModel, _) = createViewModel(authRepo = authRepo, collectionRepo = collectionRepo)

            viewModel.setInitialType(CollectionType.DOING)
            val unauthState = viewModel.uiState.first { it.error != null }
            assertFalse(unauthState.isLoggedIn)
            assertEquals("请先登录 Bangumi 账号", unauthState.error)
            assertTrue(unauthState.collections.isEmpty())

            // 用户登录成功
            authRepo.setLoggedIn(true)
            authRepo.setActiveProfile(sampleUserProfile)

            // 验证自动触发加载并清空错误态
            val loggedInState = viewModel.uiState.first { it.collections.isNotEmpty() }
            assertTrue(loggedInState.isLoggedIn)
            assertNull(loggedInState.error)
            assertEquals(1, loggedInState.collections.size)
            assertEquals(sampleSubject.id, loggedInState.collections.first().subjectId)
            assertEquals(1, collectionRepo.fetchUserCollectionsCallCount)
        }

    @Test
    fun logout_clearsCollectionsAndSetsUnauthenticatedError() =
        runTest {
            val authRepo = FakeAuthRepository(initialLoggedIn = true, initialProfile = sampleUserProfile)
            val collectionRepo = FakeCollectionRepository()
            collectionRepo.sendCollection(sampleUserCollection)
            val (viewModel, _) = createViewModel(authRepo = authRepo, collectionRepo = collectionRepo)

            viewModel.setInitialType(CollectionType.DOING)
            val loggedInState = viewModel.uiState.first { it.collections.isNotEmpty() }
            assertEquals(1, loggedInState.collections.size)

            // 账号登出
            authRepo.setLoggedIn(false)
            authRepo.setActiveProfile(null)

            // 验证已缓存的收藏数据被清空，并显示未登录提示
            val loggedOutState = viewModel.uiState.first { !it.isLoggedIn && it.error != null }
            assertEquals("请先登录 Bangumi 账号", loggedOutState.error)
            assertTrue(loggedOutState.collections.isEmpty())
        }

    @Test
    fun selectAirFilter_filtersVisibleCollectionsCorrectly() =
        runTest {
            val collectionRepo = FakeCollectionRepository()
            // finished item: totalEpisodes = 12, epStatus = 12
            val finishedItem =
                sampleUserCollection.copy(
                    subjectId = 101L,
                    epStatus = 12,
                    subject = sampleSubject.copy(totalEpisodes = 12, eps = 12),
                )
            // ongoing item: totalEpisodes = 12, epStatus = 3, airDate 2 weeks ago (always airing)
            val ongoingAirDate =
                java.time.LocalDate
                    .now()
                    .minusDays(14)
                    .toString()
            val ongoingItem =
                sampleUserCollection.copy(
                    subjectId = 102L,
                    epStatus = 3,
                    subject = sampleSubject.copy(id = 102L, totalEpisodes = 12, eps = 12, date = ongoingAirDate),
                )
            collectionRepo.sendCollection(finishedItem)
            collectionRepo.sendCollection(ongoingItem)
            val (viewModel, _) = createViewModel(collectionRepo = collectionRepo)

            viewModel.setInitialType(CollectionType.DOING)
            viewModel.uiState.first { it.collections.size == 2 }

            // 1. 全部
            viewModel.selectAirFilter(CollectionAirFilter.ALL)
            assertEquals(2, viewModel.uiState.value.visibleCollections.size)

            // 2. 已完结
            viewModel.selectAirFilter(CollectionAirFilter.FINISHED)
            val finishedFiltered = viewModel.uiState.value.visibleCollections
            assertEquals(1, finishedFiltered.size)
            assertEquals(101L, finishedFiltered.first().subjectId)

            // 3. 连载中
            viewModel.selectAirFilter(CollectionAirFilter.AIRING)
            val airingFiltered = viewModel.uiState.value.visibleCollections
            assertEquals(1, airingFiltered.size)
            assertEquals(102L, airingFiltered.first().subjectId)
        }

    @Test
    fun toggleBingeSubject_updatesBingeSubjectIdsAndFilters() =
        runTest {
            val collectionRepo = FakeCollectionRepository()
            val ongoingAirDate =
                java.time.LocalDate
                    .now()
                    .minusDays(14)
                    .toString()
            val item1 =
                sampleUserCollection.copy(
                    subjectId = 101L,
                    epStatus = 2,
                    subject = sampleSubject.copy(id = 101L, totalEpisodes = 12, eps = 12, date = ongoingAirDate),
                )
            val item2 =
                sampleUserCollection.copy(
                    subjectId = 102L,
                    epStatus = 2,
                    subject = sampleSubject.copy(id = 102L, totalEpisodes = 12, eps = 12, date = ongoingAirDate),
                )
            collectionRepo.sendCollection(item1)
            collectionRepo.sendCollection(item2)
            val (viewModel, _) = createViewModel(collectionRepo = collectionRepo)

            viewModel.setInitialType(CollectionType.DOING)
            viewModel.uiState.first { it.collections.size == 2 }

            // 初始无囤番
            assertEquals(emptySet<Long>(), viewModel.uiState.value.bingeSubjectIds)

            // 标记 101 为囤番
            viewModel.toggleBingeSubject(101L)
            val stateWithBinge = viewModel.uiState.first { it.bingeSubjectIds.contains(101L) }
            assertTrue(stateWithBinge.bingeSubjectIds.contains(101L))

            // 筛选囤番中
            viewModel.selectAirFilter(CollectionAirFilter.BINGE)
            val bingeList = viewModel.uiState.value.visibleCollections
            assertEquals(1, bingeList.size)
            assertEquals(101L, bingeList.first().subjectId)

            // 取消囤番
            viewModel.toggleBingeSubject(101L)
            val stateWithoutBinge = viewModel.uiState.first { !it.bingeSubjectIds.contains(101L) }
            assertFalse(stateWithoutBinge.bingeSubjectIds.contains(101L))
            assertTrue(
                viewModel.uiState.value.visibleCollections
                    .isEmpty(),
            )
        }

    @Test
    fun updateCollection_optimisticallyMovesItemToTargetTab() =
        runTest {
            val collectionRepo = FakeCollectionRepository()
            collectionRepo.sendCollection(sampleUserCollection)
            val (viewModel, _) = createViewModel(collectionRepo = collectionRepo)
            viewModel.setInitialType(CollectionType.DOING)
            advanceUntilIdle()

            viewModel.updateCollection(
                collection = sampleUserCollection,
                type = CollectionType.COLLECT,
                rate = 8,
                comment = "补完了",
                private = false,
                epStatus = 12,
                tags = null,
            )
            advanceUntilIdle()

            val state = viewModel.uiState.value
            assertTrue(state.collectionsByType[CollectionType.DOING].orEmpty().isEmpty())
            val moved = state.collectionsByType[CollectionType.COLLECT].orEmpty().single()
            assertEquals(CollectionType.COLLECT.value, moved.type)
            assertEquals(8, moved.rate)
            assertEquals("补完了", moved.comment)
            val event = viewModel.events.first()
            assertEquals(SharedUserCollectionsEvent.CollectionUpdated, event)
        }

    @Test
    fun updateCollection_rollsBackOnError() =
        runTest {
            val collectionRepo =
                FakeCollectionRepository().apply {
                    sendCollection(sampleUserCollection)
                    updateCollectionResult = AppResult.Error(IllegalStateException("boom"), "网络异常")
                }
            val (viewModel, _) = createViewModel(collectionRepo = collectionRepo)
            viewModel.setInitialType(CollectionType.DOING)
            advanceUntilIdle()

            viewModel.updateCollection(
                collection = sampleUserCollection,
                type = CollectionType.DROPPED,
                rate = null,
                comment = null,
                private = false,
                epStatus = null,
                tags = null,
            )
            advanceUntilIdle()

            val state = viewModel.uiState.value
            val restored = state.collectionsByType[CollectionType.DOING].orEmpty().single()
            assertEquals(sampleUserCollection, restored)
            val event = viewModel.events.first()
            assertEquals(SharedUserCollectionsEvent.UpdateFailed(serverMessage = "网络异常"), event)
        }

    @Test
    fun incrementEpisodeProgress_success_emitsUndoableEvent() =
        runTest {
            val collectionRepo = FakeCollectionRepository()
            collectionRepo.sendCollection(sampleUserCollection)
            val (viewModel, _) = createViewModel(collectionRepo = collectionRepo)
            viewModel.setInitialType(CollectionType.DOING)
            advanceUntilIdle()

            viewModel.incrementEpisodeProgress(sampleUserCollection)
            advanceUntilIdle()

            val event = viewModel.events.first()
            assertTrue(event is SharedUserCollectionsEvent.ProgressIncremented)
            event as SharedUserCollectionsEvent.ProgressIncremented
            assertEquals(sampleUserCollection.epStatus, event.previous.epStatus)
            assertEquals(sampleUserCollection.epStatus + 1, event.newEp)

            // 撤销：本地进度回退到快照值，并向仓库回写单集未看
            viewModel.undoIncrement(event.previous)
            advanceUntilIdle()
            val state = viewModel.uiState.value
            assertEquals(
                sampleUserCollection.epStatus,
                state.collections.single { it.subjectId == sampleUserCollection.subjectId }.epStatus,
            )
        }

    @Test
    fun incrementEpisodeProgress_failure_emitsSnackbarInsteadOfSilentRollback() =
        runTest {
            val collectionRepo =
                FakeCollectionRepository().apply {
                    sendCollection(sampleUserCollection)
                    updateEpisodeResult = AppResult.Error(IllegalStateException("boom"), "网络异常")
                }
            val (viewModel, _) = createViewModel(collectionRepo = collectionRepo)
            viewModel.setInitialType(CollectionType.DOING)
            advanceUntilIdle()

            viewModel.incrementEpisodeProgress(sampleUserCollection)
            advanceUntilIdle()

            // 本地回滚为快照进度
            assertEquals(
                sampleUserCollection.epStatus,
                viewModel.uiState.value.collections
                    .single { it.subjectId == sampleUserCollection.subjectId }
                    .epStatus,
            )
            // 且失败必须以事件显式提示，不能只写 state.error（列表非空时不可见）
            val event = viewModel.events.first()
            assertEquals(SharedUserCollectionsEvent.CheckinFailed(serverMessage = "网络异常"), event)
        }
}
