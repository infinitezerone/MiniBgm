import SwiftUI
import MiniBgmShared

struct CollectionsView: View {
    // Bangumi CollectionType: 1=想看, 3=在看, 2=看过
    @State private var selectedType: Int32 = 3
    @State private var items: [IosCollectionItem] = []
    @State private var pendingCount: Int32 = 0
    @State private var authState = IosAuthState(
        isLoggedIn: false,
        userId: 0,
        username: "",
        nickname: "",
        avatarUrl: ""
    )
    @State private var showAccountSheet = false

    private let tabs: [(Int32, String)] = [
        (3, "在看"),
        (1, "想看"),
        (2, "看过"),
    ]

    var body: some View {
        NavigationStack {
            VStack(spacing: 0) {
                Picker("分类", selection: $selectedType) {
                    ForEach(tabs, id: \.0) { type, label in
                        Text(label).tag(type)
                    }
                }
                .pickerStyle(.segmented)
                .padding(.horizontal)
                .padding(.vertical, 8)

                if pendingCount > 0 {
                    Button {
                        showAccountSheet = true
                    } label: {
                        HStack(spacing: 6) {
                            Image(systemName: "arrow.trianglehead.2.clockwise.rotate.90.icloud")
                                .font(.caption)
                            Text(
                                authState.isLoggedIn
                                    ? "有 \(pendingCount) 部待同步，点此立即上传"
                                    : "本地待同步 \(pendingCount) 部（点击绑定账号上传）"
                            )
                            .font(.caption)
                        }
                        .foregroundStyle(.orange)
                        .frame(maxWidth: .infinity, alignment: .leading)
                    }
                    .buttonStyle(.plain)
                    .padding(.horizontal)
                    .padding(.bottom, 6)
                }

                if items.isEmpty {
                    ContentUnavailableView {
                        Label("暂无收藏", systemImage: "bookmark")
                    } description: {
                        Text("在排期或搜索里点开任意番剧，无需登录即可标记在看与打卡进度。")
                    }
                } else {
                    List(items, id: \.subjectId) { item in
                        NavigationLink {
                            SubjectDetailView(subjectId: item.subjectId, initialTitle: item.title)
                        } label: {
                            CollectionRow(item: item) {
                                Task { await incrementProgress(item) }
                            }
                        }
                    }
                    .listStyle(.plain)
                }
            }
            .navigationTitle(authState.isLoggedIn ? "我的收藏" : "本地收藏")
            .toolbar {
                ToolbarItem(placement: .topBarTrailing) {
                    Button {
                        showAccountSheet = true
                    } label: {
                        Image(systemName: authState.isLoggedIn ? "person.crop.circle.fill" : "person.crop.circle")
                    }
                }
            }
            .sheet(isPresented: $showAccountSheet) {
                AccountSheetView(authState: authState, pendingCount: pendingCount)
            }
        }
        .task(id: selectedType) {
            await observeCollections(type: selectedType)
        }
        .task {
            await observePendingCount()
        }
        .task {
            await observeAuthState()
        }
    }

    private func observeAuthState() async {
        do {
            for try await state in MiniBgmIosBridge.shared.observeAuthState().asAsyncSequence() {
                authState = state
            }
        } catch is CancellationError {
            // 正常取消
        } catch {
            // 忽略
        }
    }

    private func observeCollections(type: Int32) async {
        do {
            for try await list in MiniBgmIosBridge.shared.observeCollections(type: type).asAsyncSequence() {
                items = list
            }
        } catch is CancellationError {
            // 切换分类正常取消
        } catch {
            // 保持当前视图
        }
    }

    private func observePendingCount() async {
        do {
            for try await count in MiniBgmIosBridge.shared.observePendingUploadCount().asAsyncSequence() {
                pendingCount = count
            }
        } catch is CancellationError {
            // 正常取消
        } catch {
            // 忽略
        }
    }

    private func incrementProgress(_ item: IosCollectionItem) async {
        let nextEp = item.epStatus + 1
        let targetType: Int32 =
            (item.totalEpisodes > 0 && nextEp >= item.totalEpisodes) ? 2 : item.type
        try? await MiniBgmIosBridge.shared.saveLocalCollection(
            subjectId: item.subjectId,
            title: item.title,
            coverUrl: item.coverUrl,
            totalEpisodes: item.totalEpisodes,
            type: targetType,
            epStatus: nextEp
        )
    }
}

private struct CollectionRow: View {
    let item: IosCollectionItem
    let onIncrement: () -> Void

    var body: some View {
        HStack(spacing: 12) {
            AsyncImage(url: URL(string: item.coverUrl)) { phase in
                switch phase {
                case .success(let image):
                    image.resizable().aspectRatio(contentMode: .fill)
                default:
                    RoundedRectangle(cornerRadius: 8)
                        .fill(Color(.secondarySystemBackground))
                        .overlay {
                            Image(systemName: "bookmark.fill")
                                .foregroundStyle(.tertiary)
                        }
                }
            }
            .frame(width: 52, height: 72)
            .clipShape(RoundedRectangle(cornerRadius: 8))

            VStack(alignment: .leading, spacing: 6) {
                Text(item.title)
                    .font(.headline)
                    .lineLimit(2)

                HStack(spacing: 8) {
                    Text(progressLabel)
                        .font(.caption.monospacedDigit())
                        .foregroundStyle(.secondary)
                    if item.isPendingUpload {
                        Text("待同步")
                            .font(.caption2)
                            .padding(.horizontal, 6)
                            .padding(.vertical, 2)
                            .background(Color.orange.opacity(0.15))
                            .foregroundStyle(.orange)
                            .clipShape(Capsule())
                    }
                }
            }

            Spacer(minLength: 8)

            if item.type == 3 && (item.totalEpisodes == 0 || item.epStatus < item.totalEpisodes) {
                Button("+1") {
                    onIncrement()
                }
                .buttonStyle(.borderedProminent)
                .controlSize(.small)
            }
        }
        .padding(.vertical, 4)
    }

    private var progressLabel: String {
        if item.totalEpisodes > 0 {
            return "看到 \(item.epStatus) / \(item.totalEpisodes) 话"
        } else {
            return "看到 \(item.epStatus) 话"
        }
    }
}
