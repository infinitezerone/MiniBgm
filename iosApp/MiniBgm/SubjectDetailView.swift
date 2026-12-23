import SwiftUI
import MiniBgmShared

struct SubjectDetailView: View {
    let subjectId: Int64
    let initialTitle: String

    @State private var detail: IosSubjectDetail?
    @State private var collection: IosCollectionItem?
    @State private var isLoading = true
    @State private var errorMessage: String?

    private let collectionTypes: [(Int32, String)] = [
        (1, "想看"),
        (3, "在看"),
        (2, "看过"),
    ]

    var body: some View {
        ScrollView {
            if isLoading {
                ProgressView("加载详情…")
                    .padding(.top, 80)
            } else if let errorMessage {
                ContentUnavailableView("加载失败", systemImage: "exclamationmark.triangle", description: Text(errorMessage))
                    .padding(.top, 60)
            } else if let detail {
                VStack(alignment: .leading, spacing: 16) {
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

                    // ── 免登录本地追番 + Outbox 打卡区 ──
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

                    if !detail.summary.isEmpty {
                        VStack(alignment: .leading, spacing: 6) {
                            Text("简介")
                                .font(.headline)
                            Text(detail.summary)
                                .font(.body)
                                .foregroundStyle(.secondary)
                        }
                    }
                }
                .padding()
            }
        }
        .navigationTitle(detail?.title ?? initialTitle)
        .navigationBarTitleDisplayMode(.inline)
        .task(id: subjectId) {
            async let detailTask: Void = loadDetail()
            async let collectionTask: Void = observeCollection()
            _ = await (detailTask, collectionTask)
        }
    }

    private func loadDetail() async {
        isLoading = true
        defer { isLoading = false }
        errorMessage = nil
        do {
            detail = try await MiniBgmIosBridge.shared.getSubjectDetail(subjectId: subjectId)
        } catch is CancellationError {
            // 忽略正常取消
        } catch {
            errorMessage = error.localizedDescription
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
