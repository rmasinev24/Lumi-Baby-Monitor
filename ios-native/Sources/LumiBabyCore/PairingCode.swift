import Foundation

public enum PairingCode {
    private static let alphabet = Array("ABCDEFGHJKLMNPQRSTUVWXYZ23456789")

    public static func normalize(_ value: String) -> String {
        value.trimmingCharacters(in: .whitespacesAndNewlines).uppercased()
    }

    public static func isValid(_ value: String) -> Bool {
        let code = normalize(value)
        return code.count == 8 && code.allSatisfy { alphabet.contains($0) }
    }

    public static func generate(using bytes: [UInt8]) -> String {
        String(bytes.prefix(8).map { alphabet[Int($0) % alphabet.count] })
    }
}
