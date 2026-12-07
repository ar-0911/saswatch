import AuthenticationServices
import CryptoKit
import Foundation
import Observation
import UIKit

/// Spotify Web API client for the watch's Playlists screen.
///
/// Login uses OAuth "Authorization Code with PKCE": the app proves it started the
/// login with a one-time secret it made itself, so no client secret is stored in the
/// app (the flow Spotify recommends for phone apps). The refresh token lives in the
/// Keychain; access tokens (1 hour) are refreshed automatically.
@MainActor
@Observable
final class Spotify: NSObject {
    struct Playlist: Codable, Identifiable, Equatable {
        let id: String
        let name: String
        let uri: String
        let tracks: Int
        let own: Bool
    }

    private(set) var connected = Keychain.string("spotify.refresh") != nil
    private(set) var playlists: [Playlist] = []
    private(set) var lastError: String?
    private(set) var userName: String?

    private let clientId = Bundle.main.object(forInfoDictionaryKey: "SpotifyClientID") as? String ?? ""
    private let redirect = Bundle.main.object(forInfoDictionaryKey: "SpotifyRedirectURI") as? String ?? "saswatch://spotify-callback"
    private let scopes = "playlist-read-private playlist-read-collaborative user-read-playback-state user-modify-playback-state user-read-private"
    private var accessToken: String?
    private var accessExpiry = Date.distantPast
    private var authSession: ASWebAuthenticationSession?

    var configured: Bool { !clientId.isEmpty }

    override init() {
        super.init()
        if let d = UserDefaults.standard.data(forKey: "spotify.playlists"),
           let p = try? JSONDecoder().decode([Playlist].self, from: d) { playlists = p }
    }

    // MARK: login

    func login() async {
        guard configured else { lastError = "Spotify Client ID missing in Local.xcconfig"; return }
        let verifier = Self.randomURLSafe(64)
        let challenge = Data(SHA256.hash(data: Data(verifier.utf8))).base64URL
        let state = Self.randomURLSafe(16)
        var c = URLComponents(string: "https://accounts.spotify.com/authorize")!
        c.queryItems = [
            .init(name: "client_id", value: clientId), .init(name: "response_type", value: "code"),
            .init(name: "redirect_uri", value: redirect), .init(name: "scope", value: scopes),
            .init(name: "code_challenge_method", value: "S256"), .init(name: "code_challenge", value: challenge),
            .init(name: "state", value: state),
        ]
        let scheme = URL(string: redirect)?.scheme ?? "saswatch"
        do {
            let callback: URL = try await withCheckedThrowingContinuation { cont in
                let s = ASWebAuthenticationSession(url: c.url!, callbackURLScheme: scheme) { url, err in
                    if let url { cont.resume(returning: url) } else { cont.resume(throwing: err ?? URLError(.cancelled)) }
                }
                s.presentationContextProvider = self
                s.prefersEphemeralWebBrowserSession = false
                authSession = s
                s.start()
            }
            let q = URLComponents(url: callback, resolvingAgainstBaseURL: false)?.queryItems ?? []
            guard q.first(where: { $0.name == "state" })?.value == state,
                  let code = q.first(where: { $0.name == "code" })?.value else {
                lastError = q.first(where: { $0.name == "error" })?.value ?? "Login cancelled"; return
            }
            try await token(["grant_type": "authorization_code", "code": code, "redirect_uri": redirect,
                             "client_id": clientId, "code_verifier": verifier])
            connected = true
            lastError = nil
            await refreshPlaylists()
        } catch {
            lastError = "Login failed: \(error.localizedDescription)"
        }
    }

    func logout() {
        Keychain.setString("spotify.refresh", nil)
        accessToken = nil; connected = false; playlists = []; userName = nil
        UserDefaults.standard.removeObject(forKey: "spotify.playlists")
    }

    private func token(_ form: [String: String]) async throws {
        var r = URLRequest(url: URL(string: "https://accounts.spotify.com/api/token")!)
        r.httpMethod = "POST"
        r.setValue("application/x-www-form-urlencoded", forHTTPHeaderField: "Content-Type")
        r.httpBody = form.map { "\($0.key)=\($0.value.formEncoded)" }.joined(separator: "&").data(using: .utf8)
        let (data, resp) = try await URLSession.shared.data(for: r)
        guard (resp as? HTTPURLResponse)?.statusCode == 200,
              let o = try JSONSerialization.jsonObject(with: data) as? [String: Any],
              let at = o["access_token"] as? String else {
            if form["grant_type"] == "refresh_token" { logout() } // refresh token revoked
            throw URLError(.userAuthenticationRequired)
        }
        accessToken = at
        accessExpiry = Date.now.addingTimeInterval(((o["expires_in"] as? Double) ?? 3600) - 60)
        if let rt = o["refresh_token"] as? String { Keychain.setString("spotify.refresh", rt) }
    }

    private func validToken() async throws -> String {
        if let t = accessToken, Date.now < accessExpiry { return t }
        guard let rt = Keychain.string("spotify.refresh") else { throw URLError(.userAuthenticationRequired) }
        try await token(["grant_type": "refresh_token", "refresh_token": rt, "client_id": clientId])
        return accessToken!
    }

    // MARK: API

    private func api(_ method: String, _ path: String, body: [String: Any]? = nil) async throws -> (Data, Int) {
        var r = URLRequest(url: URL(string: "https://api.spotify.com/v1\(path)")!)
        r.httpMethod = method
        r.setValue("Bearer \(try await validToken())", forHTTPHeaderField: "Authorization")
        if let body {
            r.setValue("application/json", forHTTPHeaderField: "Content-Type")
            r.httpBody = try JSONSerialization.data(withJSONObject: body)
        }
        let (data, resp) = try await URLSession.shared.data(for: r)
        return (data, (resp as? HTTPURLResponse)?.statusCode ?? 0)
    }

    /// Your playlists (owned and followed), newest first as Spotify orders them.
    func refreshPlaylists() async {
        guard connected else { return }
        do {
            let (me, _) = try await api("GET", "/me")
            let meObj = try JSONSerialization.jsonObject(with: me) as? [String: Any]
            let myId = meObj?["id"] as? String
            userName = meObj?["display_name"] as? String
            var out: [Playlist] = []
            var next: String? = "/me/playlists?limit=50"
            while let path = next, out.count < 200 {
                let (data, code) = try await api("GET", path)
                guard code == 200, let o = try JSONSerialization.jsonObject(with: data) as? [String: Any] else {
                    throw URLError(.badServerResponse)
                }
                for item in (o["items"] as? [[String: Any]]) ?? [] {
                    guard let id = item["id"] as? String, let uri = item["uri"] as? String else { continue }
                    let owner = (item["owner"] as? [String: Any])?["id"] as? String
                    // Feb 2026 API: "items" replaced "tracks" on playlist objects; accept both.
                    let count = ((item["items"] ?? item["tracks"]) as? [String: Any])?["total"] as? Int ?? 0
                    out.append(Playlist(id: id, name: item["name"] as? String ?? "Untitled", uri: uri, tracks: count, own: owner == myId))
                }
                next = (o["next"] as? String).map { $0.replacingOccurrences(of: "https://api.spotify.com/v1", with: "") }
            }
            playlists = out
            lastError = nil
            if let d = try? JSONEncoder().encode(out) { UserDefaults.standard.set(d, forKey: "spotify.playlists") }
        } catch {
            lastError = "Couldn't load playlists: \(error.localizedDescription)"
        }
    }

    /// Start a playlist on the iPhone's Spotify. If Spotify has no "active device",
    /// target the iPhone explicitly (it must have Spotify open recently). Returns an
    /// error message for the watch, or nil on success.
    func play(uri: String) async -> String? {
        guard connected else { return "Spotify not connected on iPhone" }
        do {
            var (_, code) = try await api("PUT", "/me/player/play", body: ["context_uri": uri])
            if code == 404 {
                let (d, _) = try await api("GET", "/me/player/devices")
                let devs = ((try JSONSerialization.jsonObject(with: d) as? [String: Any])?["devices"] as? [[String: Any]]) ?? []
                let phone = devs.first { ($0["type"] as? String) == "Smartphone" } ?? devs.first
                guard let id = phone?["id"] as? String else { return "Open Spotify on the iPhone once, then try again" }
                (_, code) = try await api("PUT", "/me/player/play?device_id=\(id)", body: ["context_uri": uri])
            }
            return (200..<300).contains(code) ? nil : "Spotify said \(code)"
        } catch {
            return "Spotify: \(error.localizedDescription)"
        }
    }

    // MARK: helpers

    private static func randomURLSafe(_ n: Int) -> String {
        var b = [UInt8](repeating: 0, count: n)
        _ = SecRandomCopyBytes(kSecRandomDefault, n, &b)
        return Data(b).base64URL
    }
}

extension Spotify: ASWebAuthenticationPresentationContextProviding {
    nonisolated func presentationAnchor(for session: ASWebAuthenticationSession) -> ASPresentationAnchor {
        MainActor.assumeIsolated {
            UIApplication.shared.connectedScenes.compactMap { ($0 as? UIWindowScene)?.keyWindow }.first ?? ASPresentationAnchor()
        }
    }
}

extension Data {
    var base64URL: String {
        base64EncodedString().replacingOccurrences(of: "+", with: "-").replacingOccurrences(of: "/", with: "_")
            .replacingOccurrences(of: "=", with: "")
    }
}

extension String {
    var formEncoded: String {
        addingPercentEncoding(withAllowedCharacters: .alphanumerics.union(CharacterSet(charactersIn: "-._~"))) ?? self
    }
}
