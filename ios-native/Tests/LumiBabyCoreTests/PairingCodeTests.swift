import XCTest
@testable import LumiBabyCore

final class PairingCodeTests: XCTestCase {
    func testNormalizesWhitespaceAndCase() {
        XCTAssertEqual(PairingCode.normalize("  abcd2345\n"), "ABCD2345")
    }

    func testAcceptsEightCharacterPwaPairingCode() {
        XCTAssertTrue(PairingCode.isValid("ABCDEFG2"))
    }

    func testRejectsAmbiguousCharactersAndWrongLength() {
        XCTAssertFalse(PairingCode.isValid("ABCI2345"))
        XCTAssertFalse(PairingCode.isValid("ABC2345"))
        XCTAssertFalse(PairingCode.isValid("ABCDEFGH9"))
    }

    func testGeneratesEightCharactersFromPwaAlphabet() {
        let code = PairingCode.generate(using: Array(0...7).map { UInt8($0) })
        XCTAssertEqual(code.count, 8)
        XCTAssertTrue(PairingCode.isValid(code))
    }
}
