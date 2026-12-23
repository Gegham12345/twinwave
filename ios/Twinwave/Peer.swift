import Foundation
import Network
import Security
import CryptoKit

// The only accepted peer certificate is the exact DER leaf advertised out of band.
// Never send the invitation token before Network.framework finishes verification.
final class Peer {
    private let queue = DispatchQueue(label: "app.twinwave.transport")
    private let connection: NWConnection
    private let invite: Invite
    private var connectResult: CheckedContinuation<Void, Error>?
    private var lastActivity = DispatchTime.now()
    private var heartbeat: DispatchSourceTimer?
    private let began = DispatchTime.now()

    init(_ invite: Invite) throws {
        self.invite = invite
        let tls = NWProtocolTLS.Options()
        let options = tls.securityProtocolOptions
        sec_protocol_options_set_min_tls_protocol_version(options, .TLSv13)
        let expected = invite.pin
        sec_protocol_options_set_verify_block(options, { _, trust, complete in
            let trustRef = sec_trust_copy_ref(trust).takeRetainedValue()
            guard let chain = SecTrustCopyCertificateChain(trustRef) as? [SecCertificate],
                  let leaf = chain.first else { complete(false); return }
            let digest = Data(SHA256.hash(data: SecCertificateCopyData(leaf) as Data))
            complete(digest == expected)
        }, queue)
        let params = NWParameters(tls: tls, tcp: NWProtocolTCP.Options())
        params.requiredInterfaceType = .wifi
        guard let port = NWEndpoint.Port(rawValue: invite.port),
              let address = IPv4Address(invite.address) else { throw WaveError("Invalid Wi-Fi address") }
        connection = NWConnection(host: .ipv4(address), port: port, using: params)
    }

    func cancel() { connection.cancel() }
    private func open() async throws {
        try await withCheckedThrowingContinuation { (result: CheckedContinuation<Void, Error>) in
            queue.async { [self] in
                connectResult = result
                connection.stateUpdateHandler = { [weak self] state in
                    guard let self, let result = self.connectResult else { return }
                    switch state {
                    case .ready: result.resume()
                    case .failed(let error): result.resume(throwing: error)
                    case .cancelled: result.resume(throwing: WaveError("Connection cancelled or timed out. Check Wi-Fi and local network access."))
                    default: return
                    }
                    self.connectResult = nil
                }
                let timer = DispatchSource.makeTimerSource(queue: queue)
                timer.schedule(deadline: .now() + 1, repeating: .seconds(1))
                timer.setEventHandler { [weak self] in
                    guard let self else { return }
                    let now = DispatchTime.now()
                    let timeout = self.connectResult == nil ? 75 : 18
                    if now > self.lastActivity + .seconds(timeout) || now > self.began + .seconds(3600) {
                        self.connection.cancel()
                    }
                }
                heartbeat = timer
                timer.resume()
                connection.start(queue: queue)
            }
        }
    }

    private func send(_ bytes: Data) async throws {
        try await withCheckedThrowingContinuation { (result: CheckedContinuation<Void, Error>) in
            connection.send(content: bytes, completion: .contentProcessed { [self] error in
                lastActivity = .now()
                if let error { result.resume(throwing: error) } else { result.resume() }
            })
        }
    }
    private func read(_ count: Int) async throws -> Data {
        var bytes = Data()
        while bytes.count < count {
            let n = count - bytes.count
            let part: Data = try await withCheckedThrowingContinuation { result in
                connection.receive(minimumIncompleteLength: min(n,16384), maximumLength: n) { [self] data, _, _, error in
                    lastActivity = .now()
                    if let error { result.resume(throwing: error) }
                    else if let data, !data.isEmpty { result.resume(returning: data) }
                    else { result.resume(throwing: WaveError("Transfer ended early. Start a new session.")) }
                }
            }
            bytes.append(part)
        }
        return bytes
    }
    private func frame<T: Decodable>(_ type: T.Type) async throws -> T {
        let prefix = try await read(4)
        let body = try await read(Wire.length(prefix))
        return try JSONDecoder().decode(type, from: body)
    }

    func exchange(outgoing: Payload?, code: String,
                  progress: @escaping @MainActor (Item,Int64) -> Void) async throws -> Payload? {
        defer {
            queue.async { [self] in heartbeat?.cancel(); heartbeat = nil; connection.cancel() }
        }
        guard (outgoing != nil) == invite.upload else {
            throw WaveError(invite.upload ? "Choose a contact or file to send first." : "Switch to Receive on iPhone first.")
        }
        try await open()
        try Task.checkCancellation()
        try await send(Wire.frame(Hello(token: invite.token, code: code, item: outgoing?.item)))
        let header = try await frame(Ready.self)
        guard header.ready else { throw WaveError("The Pixel declined.") }
        let item = header.item
        try item.validate()
        if let outgoing, outgoing.item != item { throw WaveError("The selected item changed.") }
        await progress(item,0)
        var file: URL?
        var finished = false
        defer { if !finished, let file { try? FileManager.default.removeItem(at: file.deletingLastPathComponent()) } }
        let handle: FileHandle
        if let outgoing {
            handle = try FileHandle(forReadingFrom: outgoing.file)
        } else {
            let url = try Staging.destination(item.name, reserving: item.size)
            file = url
            guard FileManager.default.createFile(atPath: url.path, contents: nil) else {
                throw WaveError("Could not create a temporary file.")
            }
            handle = try FileHandle(forWritingTo: url)
        }
        var done: Int64 = 0
        var tick = DispatchTime.now()
        do {
            while done < item.size {
                try Task.checkCancellation()
                let count = Int(min(131072,item.size-done))
                if outgoing != nil {
                    guard let data = try handle.read(upToCount: count), !data.isEmpty else {
                        throw WaveError("Source file ended early.")
                    }
                    try await send(data)
                    done += Int64(data.count)
                } else {
                    let data = try await read(count)
                    try handle.write(contentsOf: data)
                    done += Int64(data.count)
                }
                if DispatchTime.now() > tick + .milliseconds(60) || done == item.size {
                    await progress(item,done)
                    tick = .now()
                }
            }
            try handle.close()
        } catch { try? handle.close(); throw error }
        if let file {
            try await send(Wire.frame(Receipt(ok: true)))
            finished = true
            return Payload(item: item, file: file)
        }
        let receipt = try await frame(Receipt.self)
        guard receipt.ok else { throw WaveError("No receipt from Pixel.") }
        return nil
    }
}
