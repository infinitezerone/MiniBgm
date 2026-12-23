import SwiftUI
import MiniBgmShared

struct SearchView: View {
    @State private var query = ""
    @State private var results: [IosSubjectSummary] = []
    @State private var isSearching = false
    @State private var errorMessage: String?

    var body: some View {
        NavigationStack {
            Group {
                if isSearching {
                    ProgressView("搜索中…")
                        .frame(maxWidth: .infinity, maxHeight: .infinity)
                } else if let errorMessage {
                    ContentUnavailableView("搜索失败", systemImage: "exclamationmark.triangle", description: Text(errorMessage))
                } else if results.isEmpty {
                    ContentUnavailableView(
                        query.isEmpty ? "搜索番剧" : "未找到相关番剧",
                        systemImage: "magnifyingglass"
                    )
                } else {
                    List(results, id: \.id) { item in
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
                    }
                    .listStyle(.plain)
                }
            }
            .navigationTitle("搜索")
            .searchable(text: $query, prompt: "输入番剧名称")
            .onSubmit(of: .search) {
                runSearch()
            }
        }
    }

    private func runSearch() {
        let trimmed = query.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else {
            results = []
            return
        }
        isSearching = true
        errorMessage = nil
        MiniBgmIosBridge.shared.searchSubjects(
            query: trimmed,
            onSuccess: { list in
                results = list
                isSearching = false
            },
            onError: { err in
                errorMessage = err
                isSearching = false
            }
        )
    }
}
