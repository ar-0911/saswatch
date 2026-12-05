import Foundation
import Security

/// Tiny wrapper over the iOS Keychain (the phone's encrypted secret store), for the
/// watch's encryption key and the Spotify refresh token. Like a local secrets manager.
enum Keychain {
    private static let service = "dev.saswatch"

    static func get(_ account: String) -> Data? {
        let q: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: account,
            kSecReturnData as String: true,
            kSecMatchLimit as String: kSecMatchLimitOne,
        ]
        var out: AnyObject?
        return SecItemCopyMatching(q as CFDictionary, &out) == errSecSuccess ? out as? Data : nil
    }

    static func set(_ account: String, _ data: Data?) {
        let base: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: account,
        ]
        SecItemDelete(base as CFDictionary)
        guard let data else { return }
        var add = base
        add[kSecValueData as String] = data
        // Readable after the first unlock, so background Bluetooth syncs work with the phone locked.
        add[kSecAttrAccessible as String] = kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly
        SecItemAdd(add as CFDictionary, nil)
    }

    static func string(_ account: String) -> String? { get(account).flatMap { String(data: $0, encoding: .utf8) } }
    static func setString(_ account: String, _ s: String?) { set(account, s.map { Data($0.utf8) }) }
}
