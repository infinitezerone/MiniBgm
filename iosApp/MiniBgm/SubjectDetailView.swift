import SwiftUI
import MiniBgmShared

struct SubjectDetailView: View {
    let subjectId: Int64
    let initialTitle: String

    @State private var detail: IosSubjectDetail?
    @State private var isLoading = true
    @State private var errorMessage: String?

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
        .onAppear {
            loadDetail()
        }
    }

    private func loadDetail() {
        isLoading = true
        errorMessage = nil
        MiniBgmIosBridge.shared.getSubjectDetail(
            subjectId: subjectId,
            onSuccess: { data in
                detail = data
                isLoading = false
            },
            onError: { err in
                errorMessage = err
                isLoading = false
            }
        )
    }
}
