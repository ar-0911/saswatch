import CryptoKit
import Foundation
import Compression

/// Opens the watch's encrypted batches. Mirror of HealthCrypto.kt on the watch:
///   "v1:" + base64( nonce(12) || ciphertext || tag(16) ), AES-256-GCM,
///   additional data "saswatch/health/v1", plaintext = gzip(JSON lines).
/// Same format whether the batch came over Bluetooth or through Cloudflare.
enum SealedBox {
    enum Failure: Error { case format, gzip }
    static let aad = Data("saswatch/health/v1".utf8)

    static func open(_ sealed: String, key: Data) throws -> String {
        guard sealed.hasPrefix("v1:"), let raw = Data(base64Encoded: String(sealed.dropFirst(3))), raw.count > 28 else {
            throw Failure.format
        }
        let box = try AES.GCM.SealedBox(combined: raw) // nonce || ct || tag, exactly our layout
        let zipped = try AES.GCM.open(box, using: SymmetricKey(data: key), authenticating: aad)
        guard let text = String(data: try gunzip(zipped), encoding: .utf8) else { throw Failure.gzip }
        return text
    }

    /// For tests: the same thing the watch does.
    static func seal(_ text: String, key: Data) throws -> String {
        let box = try AES.GCM.seal(gzip(Data(text.utf8)), using: SymmetricKey(data: key), authenticating: aad)
        return "v1:" + box.combined!.base64EncodedString()
    }

    // MARK: gzip
    // Apple's Compression framework speaks raw DEFLATE ("ZLIB" in its naming), so we
    // strip/add the gzip header and trailer ourselves (RFC 1952).

    static func gunzip(_ d: Data) throws -> Data {
        let b = [UInt8](d)
        guard b.count > 18, b[0] == 0x1f, b[1] == 0x8b, b[2] == 8 else { throw Failure.gzip }
        let flags = b[3]
        var i = 10
        if flags & 0x04 != 0 { guard i + 2 <= b.count else { throw Failure.gzip }; i += 2 + (Int(b[i]) | (Int(b[i + 1]) << 8)) }
        if flags & 0x08 != 0 { while i < b.count && b[i] != 0 { i += 1 }; i += 1 } // file name
        if flags & 0x10 != 0 { while i < b.count && b[i] != 0 { i += 1 }; i += 1 } // comment
        if flags & 0x02 != 0 { i += 2 } // header crc
        guard i < b.count - 8 else { throw Failure.gzip }
        let size = Int(b[b.count - 4]) | Int(b[b.count - 3]) << 8 | Int(b[b.count - 2]) << 16 | Int(b[b.count - 1]) << 24
        return try inflate(Data(b[i..<(b.count - 8)]), expected: max(size, 64))
    }

    static func gzip(_ d: Data) throws -> Data {
        var out = Data([0x1f, 0x8b, 8, 0, 0, 0, 0, 0, 0, 0xff])
        out.append(try deflate(d))
        var crc = crc32(d).littleEndian
        var len = UInt32(truncatingIfNeeded: d.count).littleEndian
        out.append(Data(bytes: &crc, count: 4))
        out.append(Data(bytes: &len, count: 4))
        return out
    }

    private static func inflate(_ d: Data, expected: Int) throws -> Data {
        var capacity = expected
        while capacity < 512 * 1024 * 1024 {
            var out = Data(count: capacity)
            let n = out.withUnsafeMutableBytes { dst in
                d.withUnsafeBytes { src in
                    compression_decode_buffer(dst.bindMemory(to: UInt8.self).baseAddress!, capacity,
                                              src.bindMemory(to: UInt8.self).baseAddress!, d.count, nil, COMPRESSION_ZLIB)
                }
            }
            if n == 0 { throw Failure.gzip }
            if n < capacity { return out.prefix(n) }
            capacity *= 2 // output filled the buffer: maybe truncated, try bigger
        }
        throw Failure.gzip
    }

    private static func deflate(_ d: Data) throws -> Data {
        let capacity = d.count + 1024
        var out = Data(count: capacity)
        let n = out.withUnsafeMutableBytes { dst in
            d.withUnsafeBytes { src in
                compression_encode_buffer(dst.bindMemory(to: UInt8.self).baseAddress!, capacity,
                                          src.bindMemory(to: UInt8.self).baseAddress!, d.count, nil, COMPRESSION_ZLIB)
            }
        }
        if n == 0 { throw Failure.gzip }
        return out.prefix(n)
    }

    private static let crcTable: [UInt32] = (0..<256).map { i -> UInt32 in
        var c = UInt32(i)
        for _ in 0..<8 { c = c & 1 != 0 ? 0xEDB88320 ^ (c >> 1) : c >> 1 }
        return c
    }

    static func crc32(_ d: Data) -> UInt32 {
        var c: UInt32 = 0xFFFFFFFF
        for b in d { c = crcTable[Int((c ^ UInt32(b)) & 0xFF)] ^ (c >> 8) }
        return c ^ 0xFFFFFFFF
    }
}
