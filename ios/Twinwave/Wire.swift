import Foundation

struct WaveError: LocalizedError {
    let message: String
    init(_ message: String) { self.message = message }
    var errorDescription: String? { message }
}

struct Invite {
    let address: String
    let port: UInt16
    let token: String
    let pin: Data
    let upload: Bool

    init(_ raw: String) throws {
        let parts = raw.split(separator: "|", omittingEmptySubsequences: false).map(String.init)
        let bad = WaveError("Invalid Twinwave code. Scan a new invitation on the Pixel.")
        guard parts.count == 6, parts[0] == "TW1",
              let p = UInt16(parts[2]), p >= 1024,
              ["D","U"].contains(parts[5]) else { throw bad }
        let octets = parts[1].split(separator: ".", omittingEmptySubsequences: false)
            .compactMap { UInt8($0) }
        guard octets.count == 4, octets.map({ String($0) }).joined(separator: ".") == parts[1],
              octets[0] == 10 || (octets[0] == 192 && octets[1] == 168)
                || (octets[0] == 172 && (16...31).contains(octets[1])) else { throw bad }
        func decode(_ value: String) throws -> Data {
            let s = value.replacingOccurrences(of: "-", with: "+").replacingOccurrences(of: "_", with: "/")
            guard s.count == 43, let d = Data(base64Encoded: s + "="), d.count == 32 else { throw bad }
            return d
        }
        _ = try decode(parts[3])
        address = parts[1]
        port = p
        token = parts[3]
        pin = try decode(parts[4])
        upload = parts[5] == "U"
    }
}

struct Item: Codable, Equatable {
    let name: String
    let size: Int64
    let type: String
    static let limit: Int64 = 8 * 1024 * 1024 * 1024

    func validate() throws {
        guard size >= 0, size <= Self.limit, !name.isEmpty, !name.hasPrefix("."),
              name.utf8.count <= 220, !name.contains("/"), !name.contains("\\"),
              !name.contains(":"), name.rangeOfCharacter(from: .controlCharacters) == nil,
              type.utf8.count <= 168 else { throw WaveError("Unsupported filename or size. Limit is 8 GiB.") }
    }
    var isCard: Bool { name.lowercased().hasSuffix(".vcf") || type.lowercased().contains("vcard") }
    var formatted: String { ByteCountFormatter.string(fromByteCount: size, countStyle: .file) }
}

struct Payload: Equatable {
    let item: Item
    let file: URL
}
struct Hello: Encodable { let token: String; let code: String; let item: Item? }
struct Ready: Decodable { let ready: Bool; let item: Item }
struct Receipt: Codable { let ok: Bool }

enum Wire {
    static func frame<T: Encodable>(_ message: T) throws -> Data {
        let data = try JSONEncoder().encode(message)
        guard data.count <= 16384 else { throw WaveError("Header too long") }
        var length = UInt32(data.count).bigEndian
        return withUnsafeBytes(of: &length) { Data($0) } + data
    }
    static func length(_ prefix: Data) throws -> Int {
        let n = prefix.reduce(0) { $0 * 256 + Int($1) }
        guard prefix.count == 4, (1...16384).contains(n) else { throw WaveError("Invalid message length") }
        return n
    }
}
