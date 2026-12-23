import SwiftUI
import Observation
import MiniBgmShared

/// 共享 KMP `SharedSubjectDetailViewModel` 的 SwiftUI 生命周期包装器（`deinit` 自动释放协程）。
@MainActor
@Observable
final class SubjectDetailStore {
    private let vm: IosSubjectDetailViewModel

    var isLoading = true
    var errorMessage: String?
    var detail: IosSubjectDetail?
    var episodes: [IosEpisodeItem] = []
    var characters: [IosCharacterItem] = []
    var isDetailsLoading = false
    var comments: [IosSubjectCommentItem] = []
    var isCommunityLoading = false
    var isLoadingMoreComments = false
    var hasMoreComments = false

    init(subjectId: Int64) {
        self.vm = MiniBgmIosBridge.shared.createSubjectDetailViewModel(subjectId: subjectId)
    }

    deinit {
        vm.clear()
    }

    func observe() async {
        do {
            for try await state in vm.uiState.asAsyncSequence() {
                isLoading = state.isLoading
                errorMessage = state.errorMessage
                detail = state.detail
                episodes = state.episodes
                characters = state.characters
                isDetailsLoading = state.isDetailsLoading
                comments = state.comments
                isCommunityLoading = state.isCommunityLoading
                isLoadingMoreComments = state.isLoadingMoreComments
                hasMoreComments = state.hasMoreComments
            }
        } catch is CancellationError {
            // 页面销毁正常取消
        } catch {
            if detail == nil {
                errorMessage = error.localizedDescription
            }
        }
    }

    func loadOverview() {
        vm.loadDetailsIfNeeded()
    }

    func loadComments() {
        vm.loadCommunityIfNeeded()
    }

    func loadMoreComments() {
        vm.loadMoreComments()
    }
}

struct SubjectDetailView: View {
    let subjectId: Int64
    let initialTitle: String

    @State private var store: SubjectDetailStore
    @State private var collection: IosCollectionItem?
    @State private var selectedTab: DetailTab = .overview

    private enum DetailTab: Int, CaseIterable {
        case overview = 0
        case comments = 1

        var label: String {
            switch self {
            case .overview: return "概览"
            case .comments: return "吐槽"
            }
        }
    }

    private let collectionTypes: [(Int32, String)] = [
        (1, "想看"),
        (3, "在看"),
        (2, "看过"),
    ]

    init(subjectId: Int64, initialTitle: String) {
        self.subjectId = subjectId
        self.initialTitle = initialTitle
        self._store = State(initialValue: SubjectDetailStore(subjectId: subjectId))
    }

    var body: some View {
        ScrollView {
            if store.isLoading && store.detail == nil {
                ProgressView("加载详情…")
                    .padding(.top, 80)
            } else if let errorMessage = store.errorMessage, store.detail == nil {
                ContentUnavailableView("加载失败", systemImage: "exclamationmark.triangle", description: Text(errorMessage))
                    .padding(.top, 60)
            } else if let detail = store.detail {
                VStack(alignment: .leading, spacing: 16) {
                    headerSection(detail: detail)
                    collectionCard(detail: detail)

                    Picker("内容", selection: $selectedTab) {
                        ForEach(DetailTab.allCases, id: \.self) { tab in
                            Text(tab.label).tag(tab)
                        }
                    }
                    .pickerStyle(.segmented)
                    .onChange(of: selectedTab) { _, tab in
                        switch tab {
                        case .overview: store.loadOverview()
                        case .comments: store.loadComments()
                        }
                    }

                    if selectedTab == .overview {
                        overviewSection(detail: detail)
                    } else {
                        commentsSection
                    }
                }
                .padding()
            }
        }
        .navigationTitle(store.detail?.title ?? initialTitle)
        .navigationBarTitleDisplayMode(.inline)
        .task(id: subjectId) {
            store.loadOverview()
            async let vmTask: Void = store.observe()
            async let collectionTask: Void = observeCollection()
            _ = await (vmTask, collectionTask)
        }
    }

    private func headerSection(detail: IosSubjectDetail) -> some View {
        HStack(alignment: .top, spacing: 16) {
            AsyncImage(url: URL(string: detail.coverUrl)) { phase in
                switch phase {
                case .success(let image):
                    image.resizable().aspectRatio(contentMode: .fill)
                default:
                    RoundedRectangle(cornerRadius: 12)
                        .fill(Color(.secondarySystemBackground))
                }
            }
            .frame(width: 112, height: 156)
            .clipShape(RoundedRectangle(cornerRadius: 12))

            VStack(alignment: .leading, spacing: 8) {
                Text(detail.title)
                    .font(.title3.weight(.semibold))
                if detail.originalTitle != detail.title && !detail.originalTitle.isEmpty {
                    Text(detail.originalTitle)
                        .font(.subheadline)
                        .foregroundStyle(.secondary)
                }
                if detail.ratingScore > 0 {
                    Label(String(format: "%.1f", detail.ratingScore), systemImage: "star.fill")
                        .font(.subheadline.weight(.medium))
                        .foregroundStyle(.orange)
                }
                if !detail.airDate.isEmpty {
                    Text("首播：\(detail.airDate)")
                        .font(.caption)
                        .foregroundStyle(.secondary)
                }
                if detail.totalEpisodes > 0 {
                    Text("话数：\(detail.totalEpisodes)")
                        .font(.caption)
                        .foregroundStyle(.secondary)
                }
            }
        }
    }

    private func collectionCard(detail: IosSubjectDetail) -> some View {
        VStack(alignment: .leading, spacing: 10) {
            HStack {
                Text("追番进度")
                    .font(.headline)
                Spacer()
                if collection?.isPendingUpload == true {
                    Text("本地待同步")
                        .font(.caption2)
                        .padding(.horizontal, 8)
                        .padding(.vertical, 3)
                        .background(Color.orange.opacity(0.15))
                        .foregroundStyle(.orange)
                        .clipShape(Capsule())
                }
            }

            HStack(spacing: 8) {
                ForEach(collectionTypes, id: \.0) { type, label in
                    let isSelected = collection?.type == type
                    Button {
                        Task { await setStatus(detail: detail, type: type) }
                    } label: {
                        Text(label)
                            .font(.subheadline.weight(.medium))
                            .frame(maxWidth: .infinity)
                    }
                    .buttonStyle(.bordered)
                    .tint(isSelected ? .accentColor : .secondary)
                }
            }

            if let collection {
                HStack {
                    Text(
                        detail.totalEpisodes > 0
                            ? "已看 \(collection.epStatus) / \(detail.totalEpisodes) 话"
                            : "已看 \(collection.epStatus) 话"
                    )
                    .font(.subheadline.monospacedDigit())
                    Spacer()
                    Button {
                        Task { await updateEp(detail: detail, ep: max(0, collection.epStatus - 1)) }
                    } label: {
                        Image(systemName: "minus.circle")
                            .font(.title3)
                    }
                    .disabled(collection.epStatus <= 0)

                    Button {
                        Task { await updateEp(detail: detail, ep: collection.epStatus + 1) }
                    } label: {
                        Label("+1 打卡", systemImage: "plus.circle.fill")
                    }
                    .buttonStyle(.borderedProminent)
                    .controlSize(.small)
                    .disabled(detail.totalEpisodes > 0 && collection.epStatus >= detail.totalEpisodes)
                }
            }
        }
        .padding()
        .background(Color(.secondarySystemBackground))
        .clipShape(RoundedRectangle(cornerRadius: 12))
    }

    @ViewBuilder
    private func overviewSection(detail: IosSubjectDetail) -> some View {
        if !detail.tags.isEmpty {
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 8) {
                    ForEach(detail.tags, id: \.self) { tag in
                        Text(tag)
                            .font(.caption)
                            .padding(.horizontal, 10)
                            .padding(.vertical, 5)
                            .background(Color(.secondarySystemBackground))
                            .clipShape(Capsule())
                    }
                }
            }
        }

        if !store.episodes.isEmpty {
            VStack(alignment: .leading, spacing: 8) {
                Text("分集（\(store.episodes.count)）")
                    .font(.headline)
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 8) {
                        ForEach(store.episodes.filter(\.isMain), id: \.id) { ep in
                            let watched = (collection?.epStatus ?? 0) >= ep.number
                            Button {
                                Task { await updateEp(detail: detail, ep: ep.number) }
                            } label: {
                                Text("\(ep.number)")
                                    .font(.subheadline.monospacedDigit().weight(.medium))
                                    .frame(width: 40, height: 36)
                                    .background(watched ? Color.accentColor : Color(.secondarySystemBackground))
                                    .foregroundStyle(watched ? .white : .primary)
                                    .clipShape(RoundedRectangle(cornerRadius: 8))
                            }
                            .buttonStyle(.plain)
                        }
                    }
                }
            }
        }

        if !detail.summary.isEmpty {
            VStack(alignment: .leading, spacing: 6) {
                Text("简介")
                    .font(.headline)
                Text(detail.summary)
                    .font(.body)
                    .foregroundStyle(.secondary)
            }
        }

        if store.isDetailsLoading && store.characters.isEmpty {
            ProgressView("加载角色…")
                .frame(maxWidth: .infinity)
                .padding(.vertical, 12)
        } else if !store.characters.isEmpty {
            VStack(alignment: .leading, spacing: 8) {
                Text("角色")
                    .font(.headline)
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 12) {
                        ForEach(store.characters, id: \.id) { ch in
                            VStack(spacing: 4) {
                                AsyncImage(url: URL(string: ch.avatarUrl)) { phase in
                                    switch phase {
                                    case .success(let image):
                                        image.resizable().aspectRatio(contentMode: .fill)
                                    default:
                                        RoundedRectangle(cornerRadius: 8)
                                            .fill(Color(.secondarySystemBackground))
                                    }
                                }
                                .frame(width: 60, height: 76)
                                .clipShape(RoundedRectangle(cornerRadius: 8))

                                Text(ch.name)
                                    .font(.caption)
                                    .lineLimit(1)
                                    .frame(width: 68)
                                if !ch.roleName.isEmpty {
                                    Text(ch.roleName)
                                        .font(.caption2)
                                        .foregroundStyle(.secondary)
                                        .lineLimit(1)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    @ViewBuilder
    private var commentsSection: some View {
        if store.isCommunityLoading && store.comments.isEmpty {
            ProgressView("加载吐槽…")
                .frame(maxWidth: .infinity)
                .padding(.vertical, 24)
        } else if store.comments.isEmpty {
            ContentUnavailableView("暂无吐槽", systemImage: "bubble.left")
        } else {
            LazyVStack(alignment: .leading, spacing: 12) {
                ForEach(store.comments, id: \.id) { item in
                    VStack(alignment: .leading, spacing: 6) {
                        HStack(spacing: 8) {
                            AsyncImage(url: URL(string: item.avatarUrl)) { phase in
                                switch phase {
                                case .success(let image):
                                    image.resizable().aspectRatio(contentMode: .fill)
                                default:
                                    Circle().fill(Color(.tertiarySystemBackground))
                                }
                            }
                            .frame(width: 24, height: 24)
                            .clipShape(Circle())

                            Text(item.author.isEmpty ? "Bangumi 用户" : item.author)
                                .font(.caption.weight(.semibold))
                            Spacer()
                            if item.rate > 0 {
                                Label("\(item.rate)", systemImage: "star.fill")
                                    .font(.caption2)
                                    .foregroundStyle(.orange)
                            }
                        }
                        if !item.comment.isEmpty {
                            Text(item.comment)
                                .font(.subheadline)
                                .foregroundStyle(.primary)
                        }
                    }
                    .padding(12)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .background(Color(.secondarySystemBackground))
                    .clipShape(RoundedRectangle(cornerRadius: 10))
                }

                if store.hasMoreComments {
                    Button {
                        store.loadMoreComments()
                    } label: {
                        HStack {
                            Spacer()
                            if store.isLoadingMoreComments {
                                ProgressView()
                            } else {
                                Text("加载更多吐槽")
                            }
                            Spacer()
                        }
                    }
                    .buttonStyle(.bordered)
                }
            }
        }
    }

    private func observeCollection() async {
        do {
            for try await item in MiniBgmIosBridge.shared.observeCollection(subjectId: subjectId).asAsyncSequence() {
                collection = item
            }
        } catch is CancellationError {
            // 忽略正常取消
        } catch {
            // 忽略
        }
    }

    private func setStatus(detail: IosSubjectDetail, type: Int32) async {
        let ep: Int32
        if type == 2 && detail.totalEpisodes > 0 {
            ep = detail.totalEpisodes
        } else {
            ep = collection?.epStatus ?? 0
        }
        try? await MiniBgmIosBridge.shared.saveLocalCollection(
            subjectId: detail.id,
            title: detail.title,
            coverUrl: detail.coverUrl,
            totalEpisodes: detail.totalEpisodes,
            type: type,
            epStatus: ep
        )
    }

    private func updateEp(detail: IosSubjectDetail, ep: Int32) async {
        let targetType: Int32 =
            (detail.totalEpisodes > 0 && ep >= detail.totalEpisodes) ? 2 : (collection?.type ?? 3)
        try? await MiniBgmIosBridge.shared.saveLocalCollection(
            subjectId: detail.id,
            title: detail.title,
            coverUrl: detail.coverUrl,
            totalEpisodes: detail.totalEpisodes,
            type: targetType,
            epStatus: ep
        )
    }
}
