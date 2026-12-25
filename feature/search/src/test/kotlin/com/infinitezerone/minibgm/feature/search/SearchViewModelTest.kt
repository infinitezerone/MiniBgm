package com.infinitezerone.minibgm.feature.search

import com.infinitezerone.minibgm.core.common.AppResult
import com.infinitezerone.minibgm.core.model.CollectionType
import com.infinitezerone.minibgm.core.model.LocalSubjectMatch
import com.infinitezerone.minibgm.core.model.Rating
import com.infinitezerone.minibgm.core.model.SearchResult
import com.infinitezerone.minibgm.core.model.SubjectType
import com.infinitezerone.minibgm.core.testing.data.sampleSubject
import com.infinitezerone.minibgm.core.testing.repository.FakeAuthRepository
import com.infinitezerone.minibgm.core.testing.repository.FakeCollectionRepository
import com.infinitezerone.minibgm.core.testing.repository.FakeScheduleRepository
import com.infinitezerone.minibgm.core.testing.repository.FakeSearchRepository
import com.infinitezerone.minibgm.core.testing.util.MainDispatcherRule
import com.infinitezerone.minibgm.feature.search.R
import com.infinitezerone.minibgm.shared.presentation.search.SharedSearchUserMessage
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SearchViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private fun createViewModel(
        searchRepo: FakeSearchRepository = FakeSearchRepository(),
        collectionRepo: FakeCollectionRepository = FakeCollectionRepository(),
        authRepo: FakeAuthRepository = FakeAuthRepository(initialLoggedIn = true),
        scheduleRepo: FakeScheduleRepository = FakeScheduleRepository(),
    ) = SearchViewModel(searchRepo, collectionRepo, authRepo, scheduleRepo)

    @Test
    fun initialStateIsEmptyAndNotLoading() {
        val searchRepo = FakeSearchRepository()
        val viewModel = createViewModel(searchRepo = searchRepo)

        val state = viewModel.uiState.value
        assertEquals("", state.query)
        assertFalse(state.hasSearched)
        assertEquals(0, state.selectedType)
        assertEquals(SearchSort.MATCH, state.selectedSort)
        assertEquals(SearchViewMode.LIST, state.viewMode)
        assertFalse(state.isLoading)
        assertFalse(state.isLoadingMore)
        assertFalse(state.hasMore)
        assertEquals(0, state.totalCount)
        assertTrue(state.results.isEmpty())
        assertNull(state.error)
        assertEquals(0, searchRepo.searchCallCount)
    }

    @Test
    fun onQueryChangeUpdatesQueryWithoutTriggeringSearch() =
        runTest {
            val repository = FakeSearchRepository()
            repository.searchResult = AppResult.Success(SearchResult(total = 1, list = listOf(sampleSubject)))
            val viewModel = createViewModel(searchRepo = repository)

            viewModel.onQueryChange("芙莉莲")

            assertEquals("芙莉莲", viewModel.uiState.value.query)
            assertFalse(viewModel.uiState.value.hasSearched)
            advanceTimeBy(500)
            advanceUntilIdle()

            // 输入过程中不自动发起网络请求
            assertEquals(0, repository.searchCallCount)
            assertFalse(viewModel.uiState.value.hasSearched)
            assertTrue(
                viewModel.uiState.value.results
                    .isEmpty(),
            )
        }

    @Test
    fun onQueryChangeWithBlankResetsResultsAndDoesNotSearch() =
        runTest {
            val repository = FakeSearchRepository()
            repository.searchResult = AppResult.Success(SearchResult(total = 1, list = listOf(sampleSubject)))
            val viewModel = createViewModel(searchRepo = repository)

            viewModel.onQueryChange("芙莉莲")
            viewModel.search()
            advanceUntilIdle()
            assertEquals(1, repository.searchCallCount)
            assertEquals(1, viewModel.uiState.value.results.size)
            assertTrue(viewModel.uiState.value.hasSearched)

            viewModel.onQueryChange("   ")
            advanceUntilIdle()

            val state = viewModel.uiState.value
            assertEquals("   ", state.query)
            assertTrue(state.results.isEmpty())
            assertEquals(0, state.totalCount)
            assertFalse(state.hasMore)
            assertFalse(state.isLoading)
            assertFalse(state.hasSearched)
            assertNull(state.error)
            assertEquals(1, repository.searchCallCount)
        }

    @Test
    fun onTypeSelectSwitchesTypeAndSearchesWhenHasSearched() =
        runTest {
            val repository = FakeSearchRepository()
            repository.searchResult = AppResult.Success(SearchResult(total = 1, list = listOf(sampleSubject)))
            val viewModel = createViewModel(searchRepo = repository)

            viewModel.onQueryChange("芙莉莲")
            viewModel.search()
            advanceUntilIdle()
            assertEquals(1, repository.searchCallCount)

            viewModel.onTypeSelect(2)
            advanceUntilIdle()

            assertEquals(2, viewModel.uiState.value.selectedType)
            assertEquals(2, repository.searchCallCount)
        }

    @Test
    fun onTypeSelectDoesNotSearchWhenNotYetSearched() =
        runTest {
            val repository = FakeSearchRepository()
            val viewModel = createViewModel(searchRepo = repository)

            viewModel.onQueryChange("芙莉莲")
            viewModel.onTypeSelect(2)
            advanceUntilIdle()

            assertEquals(2, viewModel.uiState.value.selectedType)
            assertEquals(0, repository.searchCallCount)
        }

    @Test
    fun searchTriggersSearchWhenQueryPresent() =
        runTest {
            val repository = FakeSearchRepository()
            repository.searchResult = AppResult.Success(SearchResult(total = 1, list = listOf(sampleSubject)))
            val viewModel = createViewModel(searchRepo = repository)

            viewModel.onQueryChange("EVA")
            viewModel.search()
            advanceUntilIdle()

            assertEquals(1, repository.searchCallCount)
            assertEquals(1, viewModel.uiState.value.results.size)
            assertTrue(viewModel.uiState.value.hasSearched)
        }

    @Test
    fun clearQueryClearsAllState() =
        runTest {
            val repository = FakeSearchRepository()
            repository.searchResult = AppResult.Success(SearchResult(total = 1, list = listOf(sampleSubject)))
            val viewModel = createViewModel(searchRepo = repository)

            viewModel.onQueryChange("芙莉莲")
            viewModel.search()
            advanceUntilIdle()
            assertEquals(1, viewModel.uiState.value.results.size)

            viewModel.clearQuery()

            val state = viewModel.uiState.value
            assertEquals("", state.query)
            assertFalse(state.hasSearched)
            assertTrue(state.results.isEmpty())
            assertEquals(0, state.totalCount)
            assertFalse(state.hasMore)
            assertFalse(state.isLoading)
            assertNull(state.error)
        }

    @Test
    fun searchFailureSetsErrorState() =
        runTest {
            val repository = FakeSearchRepository()
            repository.searchResult = AppResult.Error(RuntimeException("网络连接失败"), "搜索请求失败")
            val viewModel = createViewModel(searchRepo = repository)

            viewModel.onQueryChange("测试")
            viewModel.search()
            advanceUntilIdle()

            val state = viewModel.uiState.value
            assertFalse(state.isLoading)
            assertTrue(state.hasSearched)
            assertTrue(state.results.isEmpty())
            assertEquals("搜索请求失败", state.error)
        }

    @Test
    fun searchSuccessClearsPreviousError() =
        runTest {
            val repository = FakeSearchRepository()
            repository.searchResult = AppResult.Error(RuntimeException("网络连接失败"), "搜索请求失败")
            val viewModel = createViewModel(searchRepo = repository)

            viewModel.onQueryChange("测试")
            viewModel.search()
            advanceUntilIdle()
            assertEquals("搜索请求失败", viewModel.uiState.value.error)

            repository.searchResult = AppResult.Success(SearchResult(total = 1, list = listOf(sampleSubject)))
            viewModel.search()
            advanceUntilIdle()

            val state = viewModel.uiState.value
            assertNull(state.error)
            assertEquals(1, state.results.size)
        }

    @Test
    fun rapidQueryChangesDoesNotTriggerSearchUntilSearchClicked() =
        runTest {
            val repository = FakeSearchRepository()
            repository.searchResult = AppResult.Success(SearchResult(total = 1, list = listOf(sampleSubject)))
            val viewModel = createViewModel(searchRepo = repository)

            viewModel.onQueryChange("a")
            advanceTimeBy(100)
            viewModel.onQueryChange("ab")
            advanceTimeBy(100)
            viewModel.onQueryChange("abc")
            advanceTimeBy(500)
            advanceUntilIdle()

            // 无论输入多快或停顿多久，未点击搜索前不发起请求
            assertEquals(0, repository.searchCallCount)
            assertEquals("abc", viewModel.uiState.value.query)
            assertFalse(viewModel.uiState.value.hasSearched)

            // 点击搜索后发起请求
            viewModel.search()
            advanceUntilIdle()
            assertEquals(1, repository.searchCallCount)
            assertTrue(viewModel.uiState.value.hasSearched)
            assertEquals("abc", viewModel.uiState.value.query)
        }

    @Test
    fun searchPopulatesTotalCountAndHasMore() =
        runTest {
            val repository = FakeSearchRepository()
            repository.searchResult =
                AppResult.Success(
                    SearchResult(
                        total = 43,
                        list = List(22) { sampleSubject.copy(id = 1000L + it) },
                    ),
                )
            val viewModel = createViewModel(searchRepo = repository)

            viewModel.onQueryChange("鬼灭之刃")
            viewModel.search()
            advanceUntilIdle()

            val state = viewModel.uiState.value
            assertEquals(22, state.results.size)
            assertEquals(43, state.totalCount)
            assertTrue(state.hasMore)
            assertFalse(state.isLoadingMore)
        }

    @Test
    fun loadMoreAppendsRemainingItemsAndCompletes() =
        runTest {
            val repository = FakeSearchRepository()
            val firstBatch = List(22) { sampleSubject.copy(id = 1000L + it) }
            repository.searchResult =
                AppResult.Success(
                    SearchResult(
                        total = 43,
                        list = firstBatch,
                    ),
                )
            val viewModel = createViewModel(searchRepo = repository)

            viewModel.onQueryChange("鬼灭之刃")
            viewModel.search()
            advanceUntilIdle()
            assertEquals(22, viewModel.uiState.value.results.size)

            val secondBatch = List(21) { sampleSubject.copy(id = 2000L + it) }
            repository.searchResult =
                AppResult.Success(
                    SearchResult(
                        total = 43,
                        list = secondBatch,
                    ),
                )

            viewModel.loadMore()
            advanceUntilIdle()

            val updatedState = viewModel.uiState.value
            assertEquals(43, updatedState.results.size)
            assertEquals(43, updatedState.totalCount)
            assertFalse(updatedState.hasMore)
            assertFalse(updatedState.isLoadingMore)
        }

    @Test
    fun onSortChangeSortsByScoreAndRank() =
        runTest {
            val repository = FakeSearchRepository()
            val item1 = sampleSubject.copy(id = 1L, rating = Rating(score = 7.5, rank = 100))
            val item2 = sampleSubject.copy(id = 2L, rating = Rating(score = 9.2, rank = 2))
            val item3 = sampleSubject.copy(id = 3L, rating = Rating(score = 8.1, rank = 20))

            repository.searchResult = AppResult.Success(SearchResult(total = 3, list = listOf(item1, item2, item3)))
            val viewModel = createViewModel(searchRepo = repository)

            viewModel.onQueryChange("测试")
            viewModel.search()
            advanceUntilIdle()

            // 切换为高分优先，验证即时排序及服务端参数传递
            viewModel.onSortChange(SearchSort.SCORE)
            advanceUntilIdle()
            assertEquals("score", repository.lastSort)
            val scoreSorted = viewModel.uiState.value.results
            assertEquals(2L, scoreSorted[0].id) // 9.2
            assertEquals(3L, scoreSorted[1].id) // 8.1
            assertEquals(1L, scoreSorted[2].id) // 7.5

            // 切换为排名靠前，验证即时排序及服务端参数传递
            viewModel.onSortChange(SearchSort.RANK)
            advanceUntilIdle()
            assertEquals("rank", repository.lastSort)
            val rankSorted = viewModel.uiState.value.results
            assertEquals(2L, rankSorted[0].id) // rank 2
            assertEquals(3L, rankSorted[1].id) // rank 20
            assertEquals(1L, rankSorted[2].id) // rank 100

            // 切换为热门收藏
            viewModel.onSortChange(SearchSort.HEAT)
            advanceUntilIdle()
            assertEquals("heat", repository.lastSort)
        }

    @Test
    fun onViewModeToggleSwitchesBetweenListAndGrid() {
        val viewModel = createViewModel()
        assertEquals(SearchViewMode.LIST, viewModel.uiState.value.viewMode)

        viewModel.onViewModeToggle()
        assertEquals(SearchViewMode.GRID, viewModel.uiState.value.viewMode)

        viewModel.onViewModeToggle()
        assertEquals(SearchViewMode.LIST, viewModel.uiState.value.viewMode)
    }

    @Test
    fun toggleCollectionWhenNotLoggedInShowsDialog() =
        runTest {
            val authRepo = FakeAuthRepository(initialLoggedIn = false)
            val viewModel = createViewModel(authRepo = authRepo)

            viewModel.toggleCollection(sampleSubject, CollectionType.DOING)
            advanceUntilIdle()

            assertTrue(viewModel.uiState.value.showLoginPromptDialog)
        }

    @Test
    fun toggleCollectionWhenLoggedInOptimisticallyUpdatesAndAdaptsVerbs() =
        runTest {
            val authRepo = FakeAuthRepository(initialLoggedIn = true)
            val collectionRepo = FakeCollectionRepository()
            val viewModel = createViewModel(collectionRepo = collectionRepo, authRepo = authRepo)

            // 书籍条目 (type = 1)
            val bookSubject = sampleSubject.copy(id = 888L, type = SubjectType.BOOK.value)

            viewModel.toggleCollection(bookSubject, CollectionType.DOING)
            advanceUntilIdle()

            // 验证 0ms 乐观更新成功
            assertEquals(CollectionType.DOING, viewModel.uiState.value.userCollections[888L])
            // 验证语义事件下发（由 UI 层解析为本地化动词文案），不在状态流里
            val message = viewModel.userMessage.first()
            assertEquals(SharedSearchUserMessage.Marked(CollectionType.DOING, SubjectType.BOOK), message)
        }

    @Test
    fun toggleCollectionWhenAlreadyInTargetTypeIsNoOp() =
        runTest {
            val authRepo = FakeAuthRepository(initialLoggedIn = true)
            val collectionRepo = FakeCollectionRepository()
            val viewModel = createViewModel(collectionRepo = collectionRepo, authRepo = authRepo)

            // 先标记为 DOING
            viewModel.toggleCollection(sampleSubject, CollectionType.DOING)
            advanceUntilIdle()

            assertEquals(CollectionType.DOING, viewModel.uiState.value.userCollections[sampleSubject.id])
            assertEquals(1, collectionRepo.updateCollectionCallCount)

            // 再次点击相同状态 DOING，应为幂等 no-op，不再发起打卡调用，保留原状态
            viewModel.toggleCollection(sampleSubject, CollectionType.DOING)
            advanceUntilIdle()

            assertEquals(CollectionType.DOING, viewModel.uiState.value.userCollections[sampleSubject.id])
            assertEquals(1, collectionRepo.updateCollectionCallCount)
        }

    @Test
    fun searchHistoryIsLoadedAndUpdatedOnSearch() =
        runTest {
            val repository = FakeSearchRepository()
            repository.setInitialHistory(listOf("命运石之门"))
            val viewModel = createViewModel(searchRepo = repository)
            advanceUntilIdle()

            assertEquals(listOf("命运石之门"), viewModel.uiState.value.searchHistory)

            viewModel.onQueryChange("芙莉莲")
            advanceTimeBy(350)
            advanceUntilIdle()

            // 仅输入未点击搜索，不计入搜索历史
            assertEquals(0, repository.addHistoryCallCount)

            viewModel.search()
            advanceUntilIdle()

            assertTrue(
                viewModel.uiState.value.searchHistory
                    .contains("芙莉莲"),
            )
            assertEquals(
                "芙莉莲",
                viewModel.uiState.value.searchHistory
                    .first(),
            )
            assertEquals(1, repository.addHistoryCallCount)
        }

    @Test
    fun deleteHistoryItemAndClearAllHistoryWorks() =
        runTest {
            val repository = FakeSearchRepository()
            repository.setInitialHistory(listOf("EVA", "电锯人", "芙莉莲"))
            val viewModel = createViewModel(searchRepo = repository)
            advanceUntilIdle()

            assertEquals(3, viewModel.uiState.value.searchHistory.size)

            viewModel.deleteHistoryItem("电锯人")
            advanceUntilIdle()
            assertEquals(listOf("EVA", "芙莉莲"), viewModel.uiState.value.searchHistory)

            viewModel.clearAllHistory()
            advanceUntilIdle()
            assertTrue(
                viewModel.uiState.value.searchHistory
                    .isEmpty(),
            )
        }

    @Test
    fun dismissLoginPrompt_clearsPrompt() =
        runTest {
            val authRepo = FakeAuthRepository(initialLoggedIn = false)
            val viewModel = createViewModel(authRepo = authRepo)
            advanceUntilIdle()

            viewModel.toggleCollection(sampleSubject, CollectionType.DOING)
            assertTrue(viewModel.uiState.value.showLoginPromptDialog)

            // 登录由独立路由接管（应用内 WebView + ECH 通道），ViewModel 只负责收起提示
            viewModel.dismissLoginPrompt()

            assertFalse(viewModel.uiState.value.showLoginPromptDialog)
        }

    @Test
    fun loadMore_advancesServerCursor_pastOverlappingPages() =
        runTest {
            // 回归：翻页 offset 曾用去重后的列表长度——当服务端某页与已有结果重叠
            // （数据漂移），去重使列表长度停滞，offset 永远追不上，翻页在重叠区间死循环
            val searchRepo = FakeSearchRepository()
            val initialPage = SearchResult(total = 50, list = (1L..20L).map { sampleSubject.copy(id = it) })
            searchRepo.searchResult = AppResult.Success(initialPage)
            val viewModel = createViewModel(searchRepo = searchRepo)

            viewModel.search("fate")
            advanceUntilIdle()
            assertEquals(20, viewModel.uiState.value.results.size)

            // 第二页与首页重叠（ids 15-34，重叠 6 条）：去重后列表仅长 34
            val overlappingPage = SearchResult(total = 50, list = (15L..34L).map { sampleSubject.copy(id = it) })
            searchRepo.searchResult = AppResult.Success(overlappingPage)
            viewModel.loadMore()
            advanceUntilIdle()
            assertEquals(34, viewModel.uiState.value.results.size)
            assertTrue(viewModel.uiState.value.hasMore)

            // 第三页请求 offset 必须是 40（服务端游标 = 20 + 20），而非列表长度 34；
            // 否则请求 offset=34 会再次返回重叠区间，翻页死循环
            val thirdPage = SearchResult(total = 50, list = (35L..44L).map { sampleSubject.copy(id = it) })
            searchRepo.searchResult = AppResult.Success(thirdPage)
            viewModel.loadMore()
            advanceUntilIdle()

            assertEquals(3, searchRepo.searchCallCount)
            assertEquals(40, searchRepo.lastSearchOffset)
            assertEquals(44, viewModel.uiState.value.results.size)
        }

    @Test
    fun offlineFallback_networkErrorShowsLocalMatchesWithSoftNotice() =
        runTest {
            val scheduleRepo =
                FakeScheduleRepository().apply {
                    searchLocalSubjectsResult = listOf(LocalSubjectMatch(bgmId = 42L, title = "Frieren", titleCn = "葬送的芙莉莲"))
                }
            val searchRepo = FakeSearchRepository().apply { searchResult = AppResult.Error(RuntimeException("超时")) }
            val viewModel = createViewModel(searchRepo = searchRepo, scheduleRepo = scheduleRepo)

            viewModel.search("芙莉莲")
            advanceUntilIdle()

            val state = viewModel.uiState.value
            assertTrue(state.error == null)
            assertTrue(state.offlineNotice != null)
            assertEquals(listOf(42L), state.localMatches.map { it.bgmId })
        }

    @Test
    fun aliasFallback_successResultsMissingLocalExactMatch_supplementsLocalHit() =
        runTest {
            val scheduleRepo =
                FakeScheduleRepository().apply {
                    searchLocalSubjectsResult = listOf(LocalSubjectMatch(bgmId = 42L, title = "Frieren", titleCn = "葬送的芙莉莲"))
                }
            val viewModel = createViewModel(scheduleRepo = scheduleRepo)

            viewModel.search("葬送的芙莉莲")
            advanceUntilIdle()

            // 网络结果（sampleSubject id != 42）未覆盖本地精确命中 → 别名兜底展示
            assertTrue(
                viewModel.uiState.value.localMatches
                    .any { it.bgmId == 42L },
            )
            assertTrue(viewModel.uiState.value.offlineNotice == null)
        }

    @Test
    fun scrollPosition_memoryAndResetGeneration() =
        runTest {
            val viewModel = createViewModel()

            viewModel.onListScrollPositionChanged(index = 7, offset = 120)
            assertEquals(7, viewModel.listScrollIndex)
            assertEquals(120, viewModel.listScrollOffset)

            val generationBefore = viewModel.searchGeneration
            viewModel.search("某作品")
            advanceUntilIdle()

            assertEquals(generationBefore + 1, viewModel.searchGeneration)
            assertEquals(0, viewModel.listScrollIndex)
            assertEquals(0, viewModel.listScrollOffset)
        }
}
