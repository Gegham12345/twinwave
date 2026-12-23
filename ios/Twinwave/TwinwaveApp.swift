import SwiftUI
import Contacts
import PhotosUI
import UniformTypeIdentifiers

@main
struct TwinwaveApp: App {
    var body: some Scene { WindowGroup { Home() } }
}

struct Home: View {
    @StateObject private var model = WaveModel()
    @State private var files = false
    @State private var photo: PhotosPickerItem?
    @Environment(\.scenePhase) private var scene
    @Environment(\.accessibilityReduceMotion) private var reduce
    private let accent = Color(red: 0.60,green: 0.95,blue: 0.79)
    private let ink = Color(red: 0.035,green: 0.16,blue: 0.14)

    var body: some View {
        ZStack(alignment: .top) {
            Color(uiColor: .systemGroupedBackground).ignoresSafeArea()
            ScrollView {
                VStack(alignment: .leading,spacing: 18) {
                    Label("Twinwave",systemImage:"dot.radiowaves.left.and.right")
                        .font(.title3.bold()).padding(.top,12)
                    Text(model.headline).font(.system(.largeTitle,design: .rounded,weight: .bold))
                    if !model.active && model.stage != .done {
                        Picker("Direction",selection: $model.sending) {
                            Text("Receive").tag(false)
                            Text("Send").tag(true)
                        }.pickerStyle(.segmented).disabled(model.busy)
                    }
                    hero
                    if !model.message.isEmpty {
                        Text(model.message).font(.callout).foregroundStyle(.secondary)
                    }
                    if model.busy { ProgressView("Preparing…") }
                    else if model.active {
                        Button("Cancel",role:.cancel) { model.stop() }.buttonStyle(.bordered)
                    } else if model.stage == .done { result }
                    else {
                        if model.sending { sources }
                        if model.ready {
                            Button { model.tap() } label: {
                                Label("Tap with NFC",systemImage:"wave.3.right")
                                    .frame(maxWidth:.infinity,minHeight:44)
                            }.buttonStyle(.borderedProminent).tint(ink).foregroundStyle(.white)
                            Button { model.scan() } label: {
                                Label("Scan Pixel QR",systemImage:"qrcode.viewfinder")
                                    .frame(maxWidth:.infinity,minHeight:44)
                            }.buttonStyle(.bordered)
                        }
                    }
                }.padding(22)
            }
            if !reduce && model.pulse > 0 {
                WavePulse(accent:accent).id(model.pulse)
                    .frame(width:1,height:1).allowsHitTesting(false)
            }
        }
        .animation(reduce ? nil : .spring(response:0.47,dampingFraction:0.82),value:model.stage)
        .onChange(of:model.sending) { _,_ in model.reset() }
        .onChange(of:scene) { _,p in if p == .background && model.active { model.stop() } }
        .onChange(of:photo) { _, selected in
            if let selected { model.pickPhoto(selected); photo = nil }
        }
        .fileImporter(isPresented:$files,allowedContentTypes:[.item],onCompletion:model.pickFile)
        .sheet(item:$model.panel) { panel in
            switch panel {
            case .scanner:
                NavigationStack {
                    Scanner(complete:model.pair).ignoresSafeArea(edges:.bottom)
                        .navigationTitle("Scan Pixel QR").navigationBarTitleDisplayMode(.inline)
                        .toolbar { Button("Cancel") { model.panel = nil } }
                }
            case .picker: CardPicker(reply:model.pickContact)
            case .review:
                if let c = model.contact {
                    CardReview(contact:c) { saved in
                        model.panel = nil
                        if saved { model.message = "Contact saved" }
                    }
                }
            }
        }
    }
    private var hero: some View {
        VStack(alignment:.leading,spacing:14) {
            Image(systemName:model.stage == .done ? "checkmark.circle.fill" : "wave.3.forward.circle.fill")
                .font(.system(size:52))
            if model.stage == .connecting {
                Text(model.code).font(.system(size:42,weight:.bold,design:.rounded)).monospacedDigit()
                Text("Confirm this code on the Pixel. Keep both apps open.")
            } else if let item = model.item {
                if let contact = model.contact {
                    Text(CNContactFormatter.string(from:contact,style:.fullName) ?? item.name).font(.title.bold())
                    ForEach(contact.phoneNumbers,id:\.identifier) { p in Text(p.value.stringValue) }
                    ForEach(contact.emailAddresses,id:\.identifier) { e in Text(e.value as String) }
                    if model.sending { Text("The whole contact card will be shared.").font(.caption) }
                } else { Text(item.name).font(.title2.bold()) }
                Text(item.formatted).font(.callout.monospacedDigit())
                if model.stage == .moving {
                    ProgressView(value:Double(model.count), total:Double(max(item.size,1))).tint(ink)
                    Text(ByteCountFormatter.string(fromByteCount:model.count,countStyle:.file) + " transferred")
                }
            } else {
                Text(model.sending ? "Choose one item" : "Ready for Pixel").font(.title.bold())
                Text(model.sending ? "On the Pixel, choose Receive from iPhone." :
                        "Share from the Pixel, then tap or scan its code. Keep both phones on the same Wi-Fi.")
            }
        }.padding(24).frame(maxWidth:.infinity,alignment:.leading)
            .foregroundStyle(ink).background(accent,in:RoundedRectangle(cornerRadius:model.active ? 46 : 28,style:.continuous))
            .shadow(color:ink.opacity(model.active ? 0.22 : 0.06),radius:model.active ? 22 : 6,y:8)
    }
    private var sources: some View {
        VStack(alignment:.leading,spacing:12) {
            Button { model.panel = .picker } label: { Label("Contact card",systemImage:"person.crop.circle") }
            PhotosPicker(selection:$photo, matching:.any(of:[.images,.videos]),preferredItemEncoding:.current) {
                Label("Photo or video",systemImage:"photo.on.rectangle")
            }
            Button { files = true } label: { Label("Choose file",systemImage:"folder") }
            if let p = model.payload { ShareLink(item:p.file) { Label("Share a copy",systemImage:"square.and.arrow.up") } }
        }.buttonStyle(.bordered)
    }
    @ViewBuilder private var result: some View {
        if let p = model.payload {
            if !model.sending {
                if model.contact != nil { Button("Review and save contact") { model.review() }.buttonStyle(.borderedProminent) }
                if p.item.type.hasPrefix("image/") || p.item.type.hasPrefix("video/") {
                    Button("Save to Photos") { model.savePhoto() }.buttonStyle(.borderedProminent)
                }
                Text("Keep a copy before clearing this temporary file.").font(.footnote)
            }
            ShareLink(item:p.file) { Label("Share or save to Files",systemImage:"square.and.arrow.up") }
        }
        Button("Clear and finish") { model.reset() }.buttonStyle(.bordered)
    }
}

private struct WavePulse: View {
    let accent: Color
    @State private var expanded = false
    var body: some View {
        ZStack {
            ForEach(0..<3,id:\.self) { i in
                Circle().stroke(accent.opacity(expanded ? 0 : 0.72),lineWidth: CGFloat(16-4*i))
                    .frame(width:440,height:440)
                    .scaleEffect(expanded ? 2.8 : 0.01)
                    .animation(.spring(response:0.85,dampingFraction:0.84).delay(0.055*Double(i)),value:expanded)
            }
        }.onAppear { expanded = true }
    }
}
