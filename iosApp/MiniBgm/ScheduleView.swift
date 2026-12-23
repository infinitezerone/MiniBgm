import SwiftUI
import Observation
import MiniBgmShared

/// 共享 KMP `ScheduleStateHolder` 的 SwiftUI 生命周期包装器（`deinit` 自动调用 `clear()` 释放协程）。
@MainActor
@Observable
final class ScheduleStore {
    private let vm: IosScheduleViewModel

    var days: [IosScheduleDay] = []
    var selectedDateString: String = ""
    var items: [IosScheduleItem] = []
    var isRefreshing: Bool = false
    var errorMessage: String?

    init() {
        self.vm = MiniBgmIosBridge.shared.createScheduleViewModel()
    }

    deinit {
        vm.clear()
    }

    func observe() async {
        do {
            for try await state in vm.uiState.asAsyncSequence() {
                days = state.days
                selectedDateString = state.selectedDateString
                items = state.items
                isRefreshing = state.isRefreshing
                errorMessage = state.errorMessage
            }
        } catch is CancellationError {
            // 页面销毁触发正常取消
        } catch {
            if items.isEmpty {
                errorMessage = error.localizedDescription
            }
        }
    }

    func selectDate(_ dateString: String) {
        vm.selectDate(dateString: dateString)
    }

    func refresh(force: Bool = false) {
        vm.refresh(force: force)
    }
}

struct ScheduleView: View {
    @State private var store = ScheduleStore()

    var body: some View {
        NavigationStack {
            VStack(spacing: 0) {
                if !store.days.isEmpty {
                    ScrollViewReader { proxy in
                        ScrollView(.horizontal, showsIndicators: false) {
                            HStack(spacing: 8) {
                                ForEach(store.days, id: \.dateString) { day in
                                    let isSelected = day.dateString == store.selectedDateString
                                    Button {
                                        store.selectDate(day.dateString)
                                    } label: {
                                        VStack(spacing: 2) {
                                            Text(day.isToday ? "今天" : weekdayText(day.weekday))
                                                .font(.caption.weight(.semibold))
                                            Text(day.shortDate)
                                                .font(.caption2.monospacedDigit())
                                        }
                                        .padding(.horizontal, 12)
                                        .padding(.vertical, 6)
                                        .background(
                                            isSelected
                                                ? Color.accentColor
                                                : Color(.secondarySystemBackground)
                                        )
                                        .foregroundStyle(isSelected ? .white : .primary)
                                        .clipShape(Capsule())
                                    }
                                    .buttonStyle(.plain)
                                    .id(day.dateString)
                                }
                            }
                            .padding(.horizontal)
                            .padding(.vertical, 8)
                        }
                        .onChange(of: store.selectedDateString) { _, newValue in
                            if !newValue.isEmpty {
                                withAnimation {
                                    proxy.scrollTo(newValue, anchor: .center)
                                }
                            }
                        }
                        .onAppear {
                            if !store.selectedDateString.isEmpty {
                                proxy.scrollTo(store.selectedDateString, anchor: .center)
                            }
                        }
                    }
                }

                Group {
                    if store.isRefreshing && store.items.isEmpty {
                        ProgressView("正在同步排期…")
                            .frame(maxWidth: .infinity, maxHeight: .infinity)
                    } else if let errorMessage = store.errorMessage, store.items.isEmpty {
                        ContentUnavailableView {
                            Label("加载失败", systemImage: "wifi.exclamationmark")
                        } description: {
                            Text(errorMessage)
                        } actions: {
                            Button("重试") {
                                store.refresh(force: true)
                            }
                        }
                    } else if store.items.isEmpty {
                        ContentUnavailableView("当日暂无排期", systemImage: "tv")
                    } else {
                        List(store.items, id: \.bgmId) { item in
                            NavigationLink {
                                SubjectDetailView(subjectId: item.bgmId, initialTitle: item.title)
                            } label: {
                                ScheduleRow(item: item)
                            }
                        }
                        .listStyle(.plain)
                        .refreshable {
                            store.refresh(force: true)
                        }
                    }
                }
            }
            .navigationTitle("放送排期")
            .toolbar {
                ToolbarItem(placement: .topBarTrailing) {
                    Button {
                        store.refresh(force: true)
                    } label: {
                        Image(systemName: "arrow.clockwise")
                    }
                    .disabled(store.isRefreshing)
                }
            }
        }
        .task {
            store.refresh(force: false)
            await store.observe()
        }
    }

    private func weekdayText(_ weekday: Int32) -> String {
        switch weekday {
        case 1: return "周一"
        case 2: return "周二"
        case 3: return "周三"
        case 4: return "周四"
        case 5: return "周五"
        case 6: return "周六"
        case 7: return "周日"
        default: return ""
        }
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
                    if item.episodeNumber > 0 {
                        Text("第 \(item.episodeNumber) 话")
                            .font(.caption)
                            .foregroundStyle(.secondary)
                    }
                    Text(item.isAired ? "已播" : "待播")
                        .font(.caption2)
                        .padding(.horizontal, 6)
                        .padding(.vertical, 2)
                        .background(
                            item.isAired
                                ? Color.secondary.opacity(0.14)
                                : Color.accentColor.opacity(0.14)
                        )
                        .foregroundStyle(item.isAired ? Color.secondary : Color.accentColor)
                        .clipShape(Capsule())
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
