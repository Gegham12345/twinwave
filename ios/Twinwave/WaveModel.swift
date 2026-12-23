import SwiftUI
import PhotosUI
import Photos
import Contacts
import CoreHaptics
import AVFoundation
import VisionKit

enum Stage: Equatable { case idle, connecting, moving, done }
enum Panel: String, Identifiable {
    case scanner, picker, review
    var id: String { rawValue }
}

@MainActor
final class WaveModel: ObservableObject {
    @Published var sending = false
    @Published var payload: Payload?
    @Published var contact: CNContact?
    @Published var stage = Stage.idle
    @Published var code = ""
    @Published var item: Item?
    @Published var count: Int64 = 0
    @Published var busy = false
    @Published var message = ""
    @Published var panel: Panel?
    @Published var pulse = 0
    private let nfc = TapReader()
    private var client: Peer?
    private var work: Task<Void,Never>?
    private var generation = UUID()
    private var engine: CHHapticEngine?
    private var player: CHHapticPatternPlayer?
    var active: Bool { stage == .moving || stage == .connecting }
    var ready: Bool { !busy && !active && (!sending || payload != nil) }
    var headline: String {
        switch stage {
        case .idle: return sending ? "Send to Pixel" : "Receive nearby"
        case .connecting: return "Check the code"
        case .moving: return sending ? "Sending…" : "Receiving…"
        case .done: return sending ? "Delivered" : "Received"
        }
    }
    init() { Task.detached { Staging.cleanup() } }

    private func impact(_ done: Bool = false) {
        pulse += 1
        do {
            guard CHHapticEngine.capabilitiesForHardware().supportsHaptics else { throw WaveError("No haptics") }
            if engine == nil { engine = try CHHapticEngine() }
            try engine?.start()
            let tap = CHHapticEvent(eventType: .hapticTransient, parameters: [
                CHHapticEventParameter(parameterID: .hapticIntensity,value: done ? 0.95 : 0.65),
                CHHapticEventParameter(parameterID: .hapticSharpness,value: 0.45)
            ], relativeTime: 0)
            let pattern = try CHHapticPattern(events: [tap],parameters: [])
            player = try engine?.makePlayer(with: pattern)
            try player?.start(atTime: CHHapticTimeImmediate)
        } catch { UIImpactFeedbackGenerator(style: .medium).impactOccurred(); engine = nil }
    }
    func reset() {
        stop()
        if let payload {
            let file = payload.file
            Task.detached { try? FileManager.default.removeItem(at: file.deletingLastPathComponent()) }
        }
        payload = nil
        item = nil
        contact = nil
        message = ""
    }
    func stop() {
        generation = UUID()
        nfc.stop()
        client?.cancel()
        work?.cancel()
        client = nil
        work = nil
        stage = .idle
        code = ""
        UIApplication.shared.isIdleTimerDisabled = false
    }
    private func use(_ selected: Payload) {
        contact = nil
        payload = selected
        item = selected.item
        if selected.item.isCard {
            do { contact = try Staging.parse(selected) }
            catch { message = error.localizedDescription }
        }
    }
    func pickContact(_ contact: CNContact?) {
        panel = nil
        guard let contact else { return }
        message = ""
        do { use(try Staging.contact(contact)) }
        catch { message = error.localizedDescription }
    }
    func pickFile(_ result: Result<URL,Error>) {
        busy = true
        message = ""
        Task {
            defer { busy = false }
            do {
                let source = try result.get()
                let file = try await Task.detached {
                    let scoped = source.startAccessingSecurityScopedResource()
                    defer { if scoped { source.stopAccessingSecurityScopedResource() } }
                    return try Staging.copy(source)
                }.value
                use(file)
            } catch { message = error.localizedDescription }
        }
    }
    func pickPhoto(_ input: PhotosPickerItem) {
        busy = true
        message = ""
        Task {
            defer { busy = false }
            do {
                guard let result = try await input.loadTransferable(type: PickedMedia.self) else {
                    throw WaveError("Could not read the original. Try Files instead.")
                }
                use(result.payload)
            } catch { message = error.localizedDescription }
        }
    }
    func review() {
        Task {
            do {
                guard try await CNContactStore().requestAccess(for: .contacts) else {
                    throw WaveError("Allow Contacts to save this card, or share the original file.")
                }
                panel = .review
            } catch { message = error.localizedDescription }
        }
    }
    func savePhoto() {
        guard let payload else { return }
        busy = true
        Task {
            defer { busy = false }
            let status = await PHPhotoLibrary.requestAuthorization(for: .addOnly)
            guard status == .authorized || status == .limited else { message = "Save to Files using Share instead."; return }
            do {
                let resource: PHAssetResourceType = payload.item.type.hasPrefix("video/") ? .video : .photo
                try await PHPhotoLibrary.shared().performChanges {
                    PHAssetCreationRequest.forAsset().addResource(with: resource,fileURL: payload.file,options: nil)
                }
                message = "Saved to Photos"
            } catch { message = "Photos could not import this format. Keep the original using Share." }
        }
    }
    func scan() {
        Task {
            let allowed = await AVCaptureDevice.requestAccess(for: .video)
            guard allowed, DataScannerViewController.isSupported, DataScannerViewController.isAvailable else {
                message = "QR scanner unavailable. Check Camera access or use NFC."
                return
            }
            panel = .scanner
        }
    }
    func tap() {
        message = ""
        nfc.scan { [weak self] result in self?.pair(result) }
    }
    func pair(_ result: Result<String,Error>) {
        panel = nil
        guard ready else { return }
        do {
            let invitation = try Invite(result.get())
            guard invitation.upload == sending else {
                throw WaveError(invitation.upload ? "Select Send and choose an item first." : "Select Receive to get the Pixel item.")
            }
            let peer = try Peer(invitation)
            client = peer
            generation = UUID()
            let id = generation
            let outgoing = sending ? payload : nil
            let digits = String(format: "%06d",Int.random(in: 0...999999))
            code = digits
            message = ""
            count = 0
            stage = .connecting
            UIApplication.shared.isIdleTimerDisabled = true
            impact()
            work = Task {
                defer {
                    if id == generation {
                        UIApplication.shared.isIdleTimerDisabled = false
                        client = nil
                        work = nil
                    }
                }
                do {
                    let received = try await peer.exchange(outgoing: outgoing,code: digits) { [weak self] item, count in
                        guard let self, self.generation == id else { return }
                        if self.stage != .moving { self.stage = .moving; self.impact() }
                        self.item = item
                        self.count = count
                    }
                    guard id == generation else { return }
                    if let received { use(received) }
                    stage = .done
                    impact(true)
                } catch {
                    guard id == generation else { return }
                    message = error.localizedDescription
                    stage = .idle
                    item = payload?.item
                }
            }
        } catch { message = error.localizedDescription }
    }
}
