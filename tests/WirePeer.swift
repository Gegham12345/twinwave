import Foundation

// Uses the same Codable models and length prefix as the iPhone.
// The harness relays standard input/output through a pinned TLS socket.
@main
struct WirePeer {
    static func main() throws {
        let input = FileHandle.standardInput
        let output = FileHandle.standardOutput
        func read(_ n: Int) throws -> Data {
            var result = Data()
            while result.count < n {
                guard let d = try input.read(upToCount: n-result.count), !d.isEmpty else { throw WaveError("EOF") }
                result.append(d)
            }
            return result
        }
        func frame<T: Decodable>(_ t: T.Type) throws -> T {
            let n = try Wire.length(read(4))
            return try JSONDecoder().decode(t, from: read(n))
        }
        let raw = CommandLine.arguments[1]
        let i = try Invite(raw)
        precondition((try? Invite(raw.replacingOccurrences(of: i.address,with:"8.8.8.8"))) == nil)
        precondition((try? Wire.length(Data([0,0,65,0]))) == nil)
        let bytes = try Data(contentsOf: URL(fileURLWithPath:CommandLine.arguments[2]))
        let item = Item(name:"photo.heic",size:Int64(bytes.count),type:"image/heic")
        try output.write(contentsOf: Wire.frame(Hello(token:i.token,code:"431729",item:i.upload ? item : nil)))
        let ready = try frame(Ready.self)
        try ready.item.validate()
        guard ready.ready && ready.item == item else { throw WaveError("Metadata mismatch") }
        if i.upload {
            try output.write(contentsOf:bytes)
            let result = try frame(Receipt.self)
            guard result.ok else { throw WaveError("No acknowledgment") }
        } else {
            guard try read(bytes.count) == bytes else { throw WaveError("Bytes changed") }
            try output.write(contentsOf:Wire.frame(Receipt(ok:true)))
        }
    }
}
