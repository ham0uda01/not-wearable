import Foundation

struct MedicalCard: Codable, Equatable {
    enum Field: String, CaseIterable, Identifiable {
        case name, blood, allergies, conditions, medication, contacts

        var id: Self { self }
        var title: String {
            switch self {
            case .name: "Name"
            case .blood: "Blood Type"
            case .allergies: "Allergies"
            case .conditions: "Conditions"
            case .medication: "Medication"
            case .contacts: "Emergency Contacts"
            }
        }
    }

    static let response = "medicalCardAck"
    var fields: [String: String] = [:]

    subscript(_ field: Field) -> String {
        get { fields[field.rawValue] ?? "" }
        set { fields[field.rawValue] = Self.limited(newValue) }
    }

    var cleaned: MedicalCard {
        var card = MedicalCard()
        for field in Field.allCases {
            let text = Self.limited(self[field]).trimmingCharacters(in: .whitespacesAndNewlines)
            if !text.isEmpty { card[field] = text }
        }
        return card
    }

    static func message(_ card: MedicalCard?, id: String) -> Data {
        let fields = card?.cleaned.fields ?? [:]
        if fields.isEmpty { return Message.json("medicalCard", ["id": id, "on": false]) }
        return Message.json("medicalCard", ["id": id, "on": true, "card": fields])
    }

    private static func limited(_ text: String) -> String {
        // Count UTF-16 units as on the watch and keep whole graphemes.
        var result = ""
        var length = 0
        for character in text where character == "\n" || !character.unicodeScalars.contains(where: CharacterSet.controlCharacters.contains) {
            length += character.utf16.count
            if length > 240 { break }
            result.append(character)
        }
        return result
    }
}
