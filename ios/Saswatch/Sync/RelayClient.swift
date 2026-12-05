import Foundation

/// Picks up batches the watch left in the Cloudflare mailbox while you were away.
///   GET  /since?cursor=N → {batches:[{id, body}], cursor, more}
///   POST /ack?upto=N     → deletes them (only after they're safely stored here)
/// Everything in the mailbox is encrypted; Cloudflare never sees the key.
struct RelayClient {
    let host: String
    let token: String

    static func fromBundle() -> RelayClient? {
        let info = Bundle.main.infoDictionary ?? [:]
        guard let host = info["RelayHost"] as? String, !host.isEmpty,
              let token = info["PhoneToken"] as? String, !token.isEmpty else { return nil }
        return RelayClient(host: host, token: token)
    }

    struct Page: Decodable {
        struct Batch: Decodable { let id: Int; let body: String }
        let batches: [Batch]
        let cursor: Int
        let more: Bool?
    }

    /// Fetch, hand each batch to `store` (decrypt + save), then ack. Returns batches stored.
    func drain(key: Data, store: (String) async -> Bool) async throws -> Int {
        var stored = 0
        var cursor = 0
        while true {
            let page: Page = try await get("/since?cursor=\(cursor)")
            if page.batches.isEmpty { break }
            var upto = cursor
            for b in page.batches {
                let text = try SealedBox.open(b.body, key: key)
                guard await store(text) else { throw URLError(.cannotWriteToFile) }
                upto = b.id
                stored += 1
            }
            try await post("/ack?upto=\(upto)")
            cursor = page.cursor
            if page.more != true { break }
        }
        return stored
    }

    private func request(_ path: String, method: String) -> URLRequest {
        var r = URLRequest(url: URL(string: "https://\(host)\(path)")!)
        r.httpMethod = method
        r.setValue("Bearer \(token)", forHTTPHeaderField: "Authorization")
        r.timeoutInterval = 30
        return r
    }

    private func get<T: Decodable>(_ path: String) async throws -> T {
        let (data, resp) = try await URLSession.shared.data(for: request(path, method: "GET"))
        try check(resp)
        return try JSONDecoder().decode(T.self, from: data)
    }

    private func post(_ path: String) async throws {
        let (_, resp) = try await URLSession.shared.data(for: request(path, method: "POST"))
        try check(resp)
    }

    private func check(_ r: URLResponse) throws {
        guard let h = r as? HTTPURLResponse, (200..<300).contains(h.statusCode) else {
            throw URLError(.badServerResponse)
        }
    }
}
