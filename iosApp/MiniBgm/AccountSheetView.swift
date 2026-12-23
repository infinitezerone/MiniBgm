import SwiftUI
import AuthenticationServices
import UIKit
import MiniBgmShared

struct AccountSheetView: View {
    @Environment(\.dismiss) private var dismiss

    let authState: IosAuthState
    let pendingCount: Int32

    @State private var patToken = ""
    @State private var isBusy = false
    @State private var statusMessage: String?
    @State private var errorMessage: String?
    @State private var webAuthCoordinator = WebAuthCoordinator()

    var body: some View {
        NavigationStack {
            Form {
                if authState.isLoggedIn {
                    loggedInSection
                } else {
                    loggedOutSection
                }

                if let statusMessage {
                    Section {
                        Label(statusMessage, systemImage: "checkmark.circle.fill")
                            .foregroundStyle(.green)
                    }
                }

                if let errorMessage {
                    Section {
                        Label(errorMessage, systemImage: "exclamationmark.triangle.fill")
                            .foregroundStyle(.red)
                    }
                }
            }
            .navigationTitle("账号与同步")
            .toolbar {
                ToolbarItem(placement: .topBarTrailing) {
                    Button("完成") { dismiss() }
                }
            }
            .disabled(isBusy)
        }
    }

    @ViewBuilder
    private var loggedInSection: some View {
        Section("当前账号") {
            HStack(spacing: 12) {
                AsyncImage(url: URL(string: authState.avatarUrl)) { phase in
                    switch phase {
                    case .success(let image):
                        image.resizable().aspectRatio(contentMode: .fill)
                    default:
                        Circle()
                            .fill(Color(.secondarySystemBackground))
                            .overlay {
                                Image(systemName: "person.fill")
                                    .foregroundStyle(.secondary)
                            }
                    }
                }
                .frame(width: 44, height: 44)
                .clipShape(Circle())

                VStack(alignment: .leading, spacing: 2) {
                    Text(authState.nickname.isEmpty ? "Bangumi 用户" : authState.nickname)
                        .font(.headline)
                    if !authState.username.isEmpty {
                        Text("@\(authState.username)")
                            .font(.caption)
                            .foregroundStyle(.secondary)
                    }
                }
            }
            .padding(.vertical, 4)
        }

        Section("云端同步") {
            HStack {
                Text("待上传记录")
                Spacer()
                Text("\(pendingCount) 条")
                    .foregroundStyle(pendingCount > 0 ? .orange : .secondary)
                    .monospacedDigit()
            }

            Button {
                Task { await syncNow() }
            } label: {
                HStack {
                    if isBusy {
                        ProgressView().padding(.trailing, 4)
                    }
                    Text("立即同步本地改动")
                }
            }
        }

        Section {
            Button("退出登录", role: .destructive) {
                Task { await logout() }
            }
        }
    }

    @ViewBuilder
    private var loggedOutSection: some View {
        Section {
            Text(
                pendingCount > 0
                    ? "当前为免登录模式，有 \(pendingCount) 条本地记录待同步。绑定 Bangumi 账号后会自动迁移并上传。"
                    : "当前为免登录模式，本地追番与打卡可正常使用。绑定 Bangumi 账号即可跨端同步。"
            )
            .font(.subheadline)
            .foregroundStyle(.secondary)
        }

        Section("方式一：Bangumi 网页授权（OAuth）") {
            Button {
                Task { await startOAuthLogin() }
            } label: {
                Label("使用 Bangumi 账号登录", systemImage: "safari")
            }

            if !MiniBgmIosBridge.shared.isOAuthConfigured() {
                Text("未配置 Info.plist 的 BgmOAuthProxyURL（Cloudflare Worker 地址），暂时可用下方个人令牌登录。")
                    .font(.caption)
                    .foregroundStyle(.secondary)
            }
        }

        Section("方式二：个人访问令牌（PAT）") {
            SecureField("粘贴 bgm.tv 个人令牌", text: $patToken)
                .textInputAutocapitalization(.never)
                .autocorrectionDisabled()

            Button {
                Task { await loginWithPAT() }
            } label: {
                HStack {
                    if isBusy {
                        ProgressView().padding(.trailing, 4)
                    }
                    Text("使用令牌登录并同步")
                }
            }
            .disabled(patToken.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
        }
    }

    private func startOAuthLogin() async {
        errorMessage = nil
        statusMessage = nil
        guard MiniBgmIosBridge.shared.isOAuthConfigured() else {
            errorMessage = "尚未配置 BgmOAuthProxyURL，请先在 Info.plist 填写换票网关地址，或使用个人令牌登录。"
            return
        }
        isBusy = true
        defer { isBusy = false }
        do {
            let authURLString = try await MiniBgmIosBridge.shared.beginOAuthLogin()
            guard let authURL = URL(string: authURLString) else {
                errorMessage = "授权链接无效"
                return
            }
            let callbackURL = try await webAuthCoordinator.authenticate(
                url: authURL,
                callbackScheme: "minibgm"
            )
            let items = URLComponents(url: callbackURL, resolvingAgainstBaseURL: false)?.queryItems
            let code = items?.first(where: { $0.name == "code" })?.value
            let state = items?.first(where: { $0.name == "state" })?.value
            try await MiniBgmIosBridge.shared.completeOAuthLogin(code: code, state: state)
            await syncNow(prefix: "登录成功，")
        } catch ASWebAuthenticationSessionError.canceledLogin {
            // 用户主动取消，不提示错误
        } catch {
            errorMessage = error.localizedDescription
        }
    }

    private func loginWithPAT() async {
        errorMessage = nil
        statusMessage = nil
        isBusy = true
        defer { isBusy = false }
        do {
            try await MiniBgmIosBridge.shared.loginWithToken(token: patToken)
            patToken = ""
            await syncNow(prefix: "登录成功，")
        } catch {
            errorMessage = error.localizedDescription
        }
    }

    private func syncNow(prefix: String = "") async {
        errorMessage = nil
        isBusy = true
        defer { isBusy = false }
        do {
            let result = try await MiniBgmIosBridge.shared.flushPendingUploads()
            statusMessage = "\(prefix)已迁移 \(result.migratedCount) · 上传 \(result.uploadedCount) · 失败 \(result.failedCount)"
        } catch {
            errorMessage = error.localizedDescription
        }
    }

    private func logout() async {
        errorMessage = nil
        statusMessage = nil
        isBusy = true
        defer { isBusy = false }
        do {
            try await MiniBgmIosBridge.shared.logout()
            statusMessage = "已退出登录，本地访客模式可继续使用"
        } catch {
            errorMessage = error.localizedDescription
        }
    }
}

@MainActor
private final class WebAuthCoordinator: NSObject, ASWebAuthenticationPresentationContextProviding {
    private var activeSession: ASWebAuthenticationSession?

    func authenticate(url: URL, callbackScheme: String) async throws -> URL {
        try await withCheckedThrowingContinuation { continuation in
            let session = ASWebAuthenticationSession(
                url: url,
                callbackURLScheme: callbackScheme
            ) { [weak self] callbackURL, error in
                self?.activeSession = nil
                if let error {
                    continuation.resume(throwing: error)
                } else if let callbackURL {
                    continuation.resume(returning: callbackURL)
                } else {
                    continuation.resume(throwing: URLError(.badServerResponse))
                }
            }
            session.presentationContextProvider = self
            session.prefersEphemeralWebBrowserSession = false
            self.activeSession = session
            if !session.start() {
                self.activeSession = nil
                continuation.resume(throwing: URLError(.cannotOpenFile))
            }
        }
    }

    func presentationAnchor(for session: ASWebAuthenticationSession) -> ASPresentationAnchor {
        let scenes = UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }
        return scenes
            .flatMap(\.windows)
            .first(where: \.isKeyWindow) ?? ASPresentationAnchor()
    }
}
