import Foundation
import CoreTransferable
import UniformTypeIdentifiers
import Contacts

enum Staging {
    static var root: URL { FileManager.default.temporaryDirectory.appendingPathComponent("exchange", isDirectory: true) }
    static func cleanup() {
        let fm = FileManager.default
        let keys: Set<URLResourceKey> = [.contentModificationDateKey]
        let dirs = (try? fm.contentsOfDirectory(at: root, includingPropertiesForKeys: Array(keys))) ?? []
        for dir in dirs {
            if let date = try? dir.resourceValues(forKeys: keys).contentModificationDate,
               date.timeIntervalSinceNow < -86400 { try? fm.removeItem(at: dir) }
        }
    }
    static func destination(_ name: String, reserving size: Int64) throws -> URL {
        let fm = FileManager.default
        try fm.createDirectory(at: root, withIntermediateDirectories: true)
        let attrs = try fm.attributesOfFileSystem(forPath: root.path)
        if let free = attrs[.systemFreeSize] as? NSNumber, free.int64Value < size + 32*1024*1024 {
            throw WaveError("Free up more space on this iPhone.")
        }
        let dir = root.appendingPathComponent(UUID().uuidString, isDirectory: true)
        try fm.createDirectory(at: dir, withIntermediateDirectories: false)
        return dir.appendingPathComponent(name)
    }
    static func copy(_ url: URL) throws -> Payload {
        let resource = try url.resourceValues(forKeys: [.fileSizeKey,.isRegularFileKey,.contentTypeKey,.isSymbolicLinkKey])
        guard resource.isRegularFile == true, resource.isSymbolicLink != true, let bytes = resource.fileSize else {
            throw WaveError("Choose a single file.")
        }
        let type = resource.contentType ?? UTType(filenameExtension: url.pathExtension)
        let mime = type?.preferredMIMEType ?? "application/octet-stream"
        var name = url.lastPathComponent
        if url.pathExtension.isEmpty, let ext = type?.preferredFilenameExtension { name += "." + ext }
        let item = Item(name: name,size: Int64(bytes),type: mime)
        try item.validate()
        let target = try destination(name, reserving: item.size)
        do {
            try FileManager.default.copyItem(at: url, to: target)
            guard try target.resourceValues(forKeys: [.fileSizeKey]).fileSize == bytes else {
                throw WaveError("The source changed. Choose the file again.")
            }
            return Payload(item: item,file: target)
        } catch { try? FileManager.default.removeItem(at: target.deletingLastPathComponent()); throw error }
    }
    static func contact(_ contact: CNContact) throws -> Payload {
        let data = try CNContactVCardSerialization.data(with: [contact])
        let item = Item(name: "Contact.vcf",size: Int64(data.count),type: "text/vcard")
        let url = try destination(item.name, reserving: item.size)
        try data.write(to: url,options: .atomic)
        return Payload(item: item,file: url)
    }
    static func parse(_ payload: Payload) throws -> CNContact {
        guard payload.item.size <= 4*1024*1024 else { throw WaveError("Large card. Use Share to keep the original.") }
        let cards = try CNContactVCardSerialization.contacts(with: Data(contentsOf: payload.file))
        guard cards.count == 1, let first = cards.first else { throw WaveError("Choose a single contact card.") }
        return first
    }
}

// The Photos provider may revoke its file as soon as this callback returns.
struct PickedMedia: Transferable {
    let payload: Payload
    static var transferRepresentation: some TransferRepresentation {
        FileRepresentation(importedContentType: .image) { file in
            PickedMedia(payload: try Staging.copy(file.file))
        }
        FileRepresentation(importedContentType: .movie) { file in
            PickedMedia(payload: try Staging.copy(file.file))
        }
    }
}
