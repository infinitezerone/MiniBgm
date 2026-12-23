import SwiftUI
import Observation
import MiniBgmShared

/// 共享 KMP `SharedSearchViewModel` 的 SwiftUI 生命周期包装器（`deinit` 自动释放协程）。
@MainActor
@Observable
final class SearchStore {
    private let vm: IosSearchViewModel

    var query: String = ""
    var hasSearched: Bool = false
    var selectedSort: String = "match"
    var isLoading: Bool = false
    var isLoadingMore: Bool = false
    var hasMore: Bool = false
    var results: [IosSubjectSummary] = []
    var searchHistory: [String] = []
    var isOfflineFallback: Bool = false
    var errorMessage: String?

    init() {
        self.vm = MiniBgmIosBridge.shared.createSearchViewModel()
    }

    deinit {
        vm.clear()
    }

    func observe() async {
        do {
            for try await state in vm.uiState.asAsyncSequence() {
                hasSearched = state.hasSearched
                selectedSort = state.selectedSort
                isLoading = state.isLoading
                isLoadingMore = state.isLoadingMore
                hasMore = state.hasMore
                results = state.results
                searchHistory = state.searchHistory
                isOfflineFallback = state.isOfflineFallback
                errorMessage = state.errorMessage
            }
        } catch is CancellationError {
            // 页面销毁触发正常取消
        } catch {
            if results.isEmpty {
                errorMessage = error.localizedDescription
            }
        }
    }

    func search(_ overrideQuery: String? = nil) {
        let target = (overrideQuery ?? query).trimmingCharacters(in: .whitespacesAndNewlines)
        guard !target.isEmpty else {
            vm.clearQuery()
            return
        }
        query = target
        vm.search(query: target)
    }

    func changeSort(_ sort: String) {
        vm.onSortChange(serverSort: sort)
    }

    func loadMore() {
        vm.loadMore()
    }

    func deleteHistoryItem(_ item: String) {
        vm.deleteHistoryItem(query: item)
    }

    func clearAllHistory() {
        vm.clearAllHistory()
    }

    func syncQueryClearedIfEmpty() {
        if query.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty && hasSearched {
            vm.clearQuery()
        }
    }
}

struct SearchView: View {
    @State private var store = SearchStore()

    private let sortOptions: [(key: String, label: String)] = [
        ("match", "相关"),
        ("heat", "热度"),
        ("score", "评分"),
        ("rank", "排名"),
    ]

    var body: some View {
        NavigationStack {
            Group {
                if !store.hasSearched && store.results.isEmpty {
                    historyOrEmptyView
                } else if store.isLoading && store.results.isEmpty {
                    ProgressView("搜索中…")
                        .frame(maxWidth: .infinity, maxHeight: .infinity)
                } else if let errorMessage = store.errorMessage, store.results.isEmpty {
                    ContentUnavailableView {
                        Label("搜索失败", systemImage: "exclamationmark.triangle")
                    } description: {
                        Text(errorMessage)
                    } actions: {
                        Button("重试") {
                            store.search()
                        }
                    }
                } else if store.results.isEmpty && !store.isOfflineFallback {
                    ContentUnavailableView("未找到相关番剧", systemImage: "magnifyingglass")
                } else {
                    resultsListView
                }
            }
            .navigationTitle("搜索")
            .searchable(text: $store.query, prompt: "输入番剧名称")
            .onChange(of: store.query) { _, _ in
                store.syncQueryClearedIfEmpty()
            }
            .onSubmit(of: .search) {
                store.search()
            }
        }
        .task {
            await store.observe()
        }
    }

    @ViewBuilder
    private var historyOrEmptyView: some View {
        if store.searchHistory.isEmpty {
            ContentUnavailableView("搜索番剧", systemImage: "magnifyingglass")
        } else {
            List {
                Section {
                    ForEach(store.searchHistory, id: \.self) { item in
                        Button {
                            store.search(item)
                        } label: {
                            HStack {
                                Image(systemName: "clock.arrow.circlepath")
                                    .foregroundStyle(.secondary)
                                Text(item)
                                    .foregroundStyle(.primary)
                                Spacer()
                            }
                        }
                        .swipeActions {
                            Button("删除", role: .destructive) {
                                store.deleteHistoryItem(item)
                            }
                        }
                    }
                } header: {
                    HStack {
                        Text("搜索历史")
                        Spacer()
                        Button("清空") {
                            store.clearAllHistory()
                        }
                        .font(.caption)
                    }
                }
            }
            .listStyle(.insetGrouped)
        }
    }

    private var resultsListView: some View {
        VStack(spacing: 0) {
            Picker("排序", selection: Binding(
                get: { store.selectedSort },
                set: { store.changeSort($0) }
            )) {
                ForEach(sortOptions, id: \.key) { opt in
                    Text(opt.label).tag(opt.key)
                }
            }
            .pickerStyle(.segmented)
            .padding(.horizontal)
            .padding(.vertical, 8)

            if store.isOfflineFallback {
                Label("网络异常，当前展示本地索引结果", systemImage: "wifi.slash")
                    .font(.caption)
                    .foregroundStyle(.orange)
                    .padding(.bottom, 6)
            }

            List {
                ForEach(store.results, id: \.id) { item in
                    NavigationLink {
                        SubjectDetailView(subjectId: item.id, initialTitle: item.title)
                    } label: {
                        HStack(spacing: 12) {
                            AsyncImage(url: URL(string: item.coverUrl)) { phase in
                                switch phase {
                                case .success(let image):
                                    image.resizable().aspectRatio(contentMode: .fill)
                                default:
                                    RoundedRectangle(cornerRadius: 8)
                                        .fill(Color(.secondarySystemBackground))
                                }
                            }
                            .frame(width: 52, height: 72)
                            .clipShape(RoundedRectangle(cornerRadius: 8))

                            VStack(alignment: .leading, spacing: 4) {
                                Text(item.title)
                                    .font(.headline)
                                    .lineLimit(2)
                                if !item.subtitle.isEmpty {
                                    Text(item.subtitle)
                                        .font(.caption)
                                        .foregroundStyle(.secondary)
                                        .lineLimit(1)
                                }
                                HStack(spacing: 8) {
                                    if item.ratingScore > 0 {
                                        Label(String(format: "%.1f", item.ratingScore), systemImage: "star.fill")
                                            .font(.caption)
                                            .foregroundStyle(.orange)
                                    }
                                    if !item.airDate.isEmpty {
                                        Text(item.airDate)
                                            .font(.caption)
                                            .foregroundStyle(.secondary)
                                    }
                                }
                            }
                        }
                        .padding(.vertical, 2)
                    }
                    .onAppear {
                        if item.id == store.results.last?.id && store.hasMore {
                            store.loadMore()
                        }
                    }
                }

                if store.isLoadingMore {
                    HStack {
                        Spacer()
                        ProgressView()
                        Spacer()
                    }
                    .listRowSeparator(.hidden)
                }
            }
            .listStyle(.plain)
        }
    }
}
