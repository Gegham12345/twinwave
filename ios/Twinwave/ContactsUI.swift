import SwiftUI
import Contacts
import ContactsUI

struct CardPicker: UIViewControllerRepresentable {
    let reply: (CNContact?) -> Void
    func makeCoordinator() -> Coordinator { Coordinator(reply) }
    func makeUIViewController(context: Context) -> CNContactPickerViewController {
        let vc = CNContactPickerViewController()
        vc.delegate = context.coordinator
        return vc
    }
    func updateUIViewController(_ controller: CNContactPickerViewController, context: Context) {}
    final class Coordinator: NSObject, CNContactPickerDelegate {
        let reply: (CNContact?) -> Void
        init(_ reply: @escaping (CNContact?) -> Void) { self.reply = reply }
        func contactPicker(_ picker: CNContactPickerViewController, didSelect contact: CNContact) { reply(contact) }
        func contactPickerDidCancel(_ picker: CNContactPickerViewController) { reply(nil) }
    }
}

struct CardReview: UIViewControllerRepresentable {
    let contact: CNContact
    let done: (Bool) -> Void
    func makeCoordinator() -> Coordinator { Coordinator(done) }
    func makeUIViewController(context: Context) -> UINavigationController {
        let controller = CNContactViewController(forNewContact: contact)
        controller.contactStore = CNContactStore()
        controller.delegate = context.coordinator
        return UINavigationController(rootViewController: controller)
    }
    func updateUIViewController(_ controller: UINavigationController,context: Context) {}
    final class Coordinator: NSObject,CNContactViewControllerDelegate {
        let done: (Bool) -> Void
        init(_ done: @escaping (Bool) -> Void) { self.done = done }
        func contactViewController(_ viewController: CNContactViewController, didCompleteWith contact: CNContact?) {
            done(contact != nil)
        }
    }
}
