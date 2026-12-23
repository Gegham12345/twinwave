import SwiftUI
import CoreNFC
import VisionKit
import Vision
import AVFoundation

final class TapReader: NSObject, NFCTagReaderSessionDelegate {
    private var session: NFCTagReaderSession?
    private var completion: ((Result<String,Error>) -> Void)?
    func scan(_ reply: @escaping (Result<String,Error>) -> Void) {
        guard NFCReaderSession.readingAvailable, session == nil,
              let reader = NFCTagReaderSession(pollingOption: .iso14443, delegate: self, queue: .main) else {
            reply(.failure(WaveError("NFC is unavailable. Use the QR scanner."))); return
        }
        completion = reply
        session = reader
        reader.alertMessage = "Hold the top of this iPhone near the back of the unlocked Pixel."
        reader.begin()
    }
    func stop() { completion = nil; session?.invalidate(); session = nil }
    func tagReaderSessionDidBecomeActive(_ session: NFCTagReaderSession) {}
    func tagReaderSession(_ session: NFCTagReaderSession, didInvalidateWithError error: Error) {
        guard session === self.session else { return }
        let reply = completion
        completion = nil
        self.session = nil
        reply?(.failure(error))
    }
    func tagReaderSession(_ session: NFCTagReaderSession, didDetect tags: [NFCTag]) {
        guard tags.count == 1, case .iso7816(let tag) = tags[0] else {
            session.invalidate(errorMessage: "Only hold the Pixel nearby."); return
        }
        session.connect(to: tags[0]) { [weak self] error in
            guard error == nil else { session.invalidate(errorMessage: "Try the QR code."); return }
            // Core NFC selects F0545741564501 from Info.plist before dispatching the tag.
            let read = NFCISO7816APDU(instructionClass: 0x80, instructionCode: 0xCA, p1Parameter: 0,
                                      p2Parameter: 0, data: Data(), expectedResponseLength: 256)
            tag.sendCommand(apdu: read) { data, sw1, sw2, error in
                guard error == nil, sw1 == 0x90, sw2 == 0, let text = String(data: data,encoding: .utf8) else {
                    session.invalidate(errorMessage: "Invitation unavailable. Use QR."); return
                }
                DispatchQueue.main.async {
                    guard let self, self.session === session else { return }
                    session.alertMessage = "Pixel found"
                    let reply = self.completion
                    self.completion = nil
                    self.session = nil
                    session.invalidate()
                    reply?(.success(text))
                }
            }
        }
    }
}

@MainActor
struct Scanner: UIViewControllerRepresentable {
    let complete: (Result<String,Error>) -> Void
    func makeCoordinator() -> Coordinator { Coordinator(complete) }
    func makeUIViewController(context: Context) -> DataScannerViewController {
        let scanner = DataScannerViewController(recognizedDataTypes: [.barcode(symbologies: [.qr])],
            qualityLevel: .balanced, recognizesMultipleItems: false, isHighlightingEnabled: true)
        scanner.delegate = context.coordinator
        DispatchQueue.main.async {
            do { try scanner.startScanning() }
            catch { context.coordinator.finish(.failure(error)) }
        }
        return scanner
    }
    func updateUIViewController(_ uiViewController: DataScannerViewController, context: Context) {}
    static func dismantleUIViewController(_ controller: DataScannerViewController, coordinator: Coordinator) {
        controller.stopScanning()
    }
    @MainActor final class Coordinator: NSObject, DataScannerViewControllerDelegate {
        private var reply: ((Result<String,Error>) -> Void)?
        init(_ reply: @escaping (Result<String,Error>) -> Void) { self.reply = reply }
        func finish(_ result: Result<String,Error>) { let f = reply; reply = nil; f?(result) }
        func dataScanner(_ dataScanner: DataScannerViewController, didAdd addedItems: [RecognizedItem],
                         allItems: [RecognizedItem]) {
            for case .barcode(let b) in addedItems {
                guard let text = b.payloadStringValue, text.hasPrefix("TW1|") else { continue }
                dataScanner.stopScanning()
                finish(.success(text))
                break
            }
        }
        func dataScanner(_ dataScanner: DataScannerViewController,
                         becameUnavailableWithError error: DataScannerViewController.ScanningUnavailable) {
            finish(.failure(error))
        }
    }
}
