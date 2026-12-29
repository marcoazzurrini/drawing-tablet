import Foundation
import Security

// Use a single local login Keychain item. Never delete a legacy preference
// until its replacement has been stored successfully.
struct PairingStore {
    private let query: [String: Any] = [
        kSecClass as String: kSecClassGenericPassword,
        kSecAttrService as String: "io.marco.slate",
        kSecAttrAccount as String: "paired-tablet"
    ]
    private let defaults = UserDefaults.standard

    private func check(_ result: OSStatus) throws {
        guard result == errSecSuccess else {
            throw NSError(domain: NSOSStatusErrorDomain, code: Int(result))
        }
    }

    func load() throws -> Data? {
        var request = query
        request[kSecReturnData as String] = true
        var item: CFTypeRef?
        let result = SecItemCopyMatching(request as CFDictionary, &item)
        if result == errSecItemNotFound {
            guard let legacy = defaults.data(forKey: "pairedV2"), legacy.count == 16 else { return nil }
            try save(legacy)
            return legacy
        }
        try check(result)
        guard let data = item as? Data, data.count == 16 else {
            throw NSError(domain: NSOSStatusErrorDomain, code: Int(errSecDecode))
        }
        clearLegacy()
        return data
    }

    func save(_ data: Data) throws {
        var item = query
        item[kSecValueData as String] = data
        let result = SecItemAdd(item as CFDictionary, nil)
        if result == errSecDuplicateItem {
            try check(SecItemUpdate(query as CFDictionary, [kSecValueData as String: data] as CFDictionary))
        } else { try check(result) }
        clearLegacy()
    }

    func forget() throws {
        let result = SecItemDelete(query as CFDictionary)
        if result != errSecItemNotFound { try check(result) }
        clearLegacy()
    }

    private func clearLegacy() {
        defaults.removeObject(forKey: "pairedV2")
        defaults.removeObject(forKey: "pairing")
    }
}
