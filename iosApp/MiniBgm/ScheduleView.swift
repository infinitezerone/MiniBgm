import SwiftUI
import MiniBgmShared

struct ScheduleView: View {
    @State private var selectedWeekday: Int32 = Self.currentWeekday()
    @State private var items: [IosScheduleItem] = []
    @State private var isLoading = false
    @State private var errorMessage: String?

    private let weekdays: [(Int32, String)] = [
        (1, "一"), (2, "二"), (3, "三"), (4, "四"),
        (5, "五"), (6, "六"), (7, "日"),
    ]

    var body: some View {
        NavigationStack {
            VStack(spacing: 0) {
                Picker("星期", selection: $selectedWeekday) {
                    ForEach(weekdays, id: \.0) { day, label in
                        Text(label).tag(day)
                    }
                }
                .pickerStyle(.segmented)
                .padding(.horizontal)
                .padding(.vertical, 8)

                Group {
                    if isLoading && items.isEmpty {
                        ProgressView("正在同步排期…")
                            .frame(maxWidth: .infinity, maxHeight: .infinity)
                    } else if let errorMessage, items.isEmpty {
                        ContentUnavailableView {
                            Label("加载失败", systemImage: "wifi.exclamationmark")
                        } description: {
                            Text(errorMessage)
                        } actions: {
                            Button("重试") {
                                refresh()
                            }
                        }
                    } else if items.isEmpty {
                        ContentUnavailableView("当日暂无排期", systemImage: "tv")
                    } else {
                        List(items, id: \.bgmId) { item in
                            NavigationLink {
                                SubjectDetailView(subjectId: item.bgmId, initialTitle: item.title)
                            } label: {
                                ScheduleRow(item: item)
                            }
                        }
                        .listStyle(.plain)
                        .refreshable {
                            await refreshAsync()
                        }
                    }
                }
            }
            .navigationTitle("放送排期")
            .toolbar {
                ToolbarItem(placement: .topBarTrailing) {
                    Button {
                        refresh()
                    } label: {
                        Image(systemName: "arrow.clockwise")
                    }
                    .disabled(isLoading)
                }
            }
        }
        .onAppear {
            if items.isEmpty {
                refresh()
            }
        }
        .onChange(of: selectedWeekday) { _, newDay in
            loadCached(weekday: newDay)
        }
    }

    private func loadCached(weekday: Int32) {
        errorMessage = nil
        MiniBgmIosBridge.shared.loadSchedulesForWeekday(
            weekday: weekday,
            onSuccess: { list in
                items = list
            },
            onError: { err in
                errorMessage = err
            }
        )
    }

    private func refresh() {
        isLoading = true
        errorMessage = nil
        MiniBgmIosBridge.shared.refreshAndLoadSchedules(
            weekday: selectedWeekday,
            onSuccess: { list in
                items = list
                isLoading = false
            },
            onError: { err in
                errorMessage = err
                isLoading = false
            }
        )
    }

    private func refreshAsync() async {
        await withCheckedContinuation { continuation in
            MiniBgmIosBridge.shared.refreshAndLoadSchedules(
                weekday: selectedWeekday,
                onSuccess: { list in
                    items = list
                    errorMessage = nil
                    continuation.resume()
                },
                onError: { err in
                    errorMessage = err
                    continuation.resume()
                }
            )
        }
    }

    private static func currentWeekday() -> Int32 {
        let appleWeekday = Calendar.current.component(.weekday, from: Date())
        // Apple: 1=Sun, 2=Mon...7=Sat -> Bangumi/MiniBgm: 1=Mon...7=Sun
        return appleWeekday == 1 ? 7 : Int32(appleWeekday - 1)
    }
}

private struct ScheduleRow: View {
    let item: IosScheduleItem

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
                            Image(systemName: "photo")
                                .foregroundStyle(.tertiary)
                        }
                }
            }
            .frame(width: 56, height: 76)
            .clipShape(RoundedRectangle(cornerRadius: 8))

            VStack(alignment: .leading, spacing: 6) {
                Text(item.title)
                    .font(.headline)
                    .lineLimit(2)

                HStack(spacing: 8) {
                    if !item.timeText.isEmpty {
                        Label(item.timeText, systemImage: "clock")
                            .font(.caption)
                            .foregroundStyle(.secondary)
                    }
                    if item.nextEpisodeNumber > 0 {
                        Text("第 \(item.nextEpisodeNumber) 话")
                            .font(.caption)
                            .foregroundStyle(.secondary)
                    }
                }

                if item.ratingScore > 0 {
                    Label(String(format: "%.1f", item.ratingScore), systemImage: "star.fill")
                        .font(.caption.weight(.medium))
                        .foregroundStyle(.orange)
                }
            }
        }
        .padding(.vertical, 4)
    }
}
