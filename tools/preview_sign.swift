// macOS-only local preview signer. Never run it from the PR workflow.
// The encrypted PKCS#12 and its random password live together in a local,
// non-synchronizing Keychain item. Only the public fingerprint is printed.
import Foundation
import Security
import CryptoKit

struct Problem: Error, CustomStringConvertible {
    let description: String
    init(_ value: String) { description = value }
}

let fileManager = FileManager.default
let arguments = Array(CommandLine.arguments.dropFirst())
let alias = "localscribe-android-preview"
let identity: [String: Any] = [
    kSecClass as String: kSecClassGenericPassword,
    kSecAttrService as String: "org.localscribe.release.android.preview.v1",
    kSecAttrAccount as String: alias,
    kSecAttrSynchronizable as String: false
]

struct SigningMaterial: Codable {
    let container: Data
    let passphrase: String
}

func call(_ path: String, _ args: [String], input: String = "") throws -> Data {
    let task = Process(), stdin = Pipe(), stdout = Pipe()
    task.executableURL = URL(fileURLWithPath: path)
    task.arguments = args
    task.standardInput = stdin
    task.standardOutput = stdout
    task.standardError = FileHandle.nullDevice
    try task.run()
    stdin.fileHandleForWriting.write(Data(input.utf8))
    stdin.fileHandleForWriting.closeFile()
    let value = stdout.fileHandleForReading.readDataToEndOfFile()
    task.waitUntilExit()
    guard task.terminationStatus == 0 else {
        throw Problem("Failed: " + URL(fileURLWithPath: path).lastPathComponent + " " + (args.first ?? ""))
    }
    return value
}

func load() throws -> SigningMaterial? {
    var query = identity
    query[kSecReturnData as String] = true
    query[kSecMatchLimit as String] = kSecMatchLimitOne
    var result: CFTypeRef?
    let status = SecItemCopyMatching(query as CFDictionary, &result)
    if status == errSecItemNotFound { return nil }
    guard status == errSecSuccess, let data = result as? Data else {
        throw Problem("Keychain read failed (OSStatus \(status))")
    }
    return try PropertyListDecoder().decode(SigningMaterial.self, from: data)
}

func create(_ keytool: String, _ store: URL) throws -> SigningMaterial {
    guard try load() == nil else { throw Problem("Existing preview identity left untouched") }
    var bytes = [UInt8](repeating: 0, count: 32)
    guard SecRandomCopyBytes(kSecRandomDefault, bytes.count, &bytes) == errSecSuccess else {
        throw Problem("Could not obtain system randomness")
    }
    let password = Data(bytes).base64EncodedString()
    _ = try call(keytool, ["-genkeypair", "-alias", alias, "-dname", "CN=LocalScribe Android Preview",
                           "-keystore", store.path, "-storetype", "PKCS12", "-validity", "10950",
                           "-keyalg", "EC", "-groupname", "secp256r1", "-sigalg", "SHA256withECDSA"],
                 input: password + "\n" + password + "\n")
    let material = try SigningMaterial(container: Data(contentsOf: store), passphrase: password)
    let encoder = PropertyListEncoder()
    encoder.outputFormat = .binary
    var item = identity
    item[kSecAttrLabel as String] = "LocalScribe Android Preview"
    item[kSecValueData as String] = try encoder.encode(material)
    let status = SecItemAdd(item as CFDictionary, nil)
    guard status == errSecSuccess else { throw Problem("Keychain save failed (OSStatus \(status))") }
    guard let saved = try load(), saved.container == material.container, saved.passphrase == password else {
        throw Problem("Preview identity could not be confirmed")
    }
    return saved
}

func run() throws {
    let env = ProcessInfo.processInfo.environment
    guard let java = env["JAVA_HOME"], let sdk = env["ANDROID_HOME"] else {
        throw Problem("JAVA_HOME and ANDROID_HOME are required")
    }
    guard arguments == ["init"] || arguments == ["fingerprint"] ||
            (arguments.count == 4 && arguments[0] == "sign") else {
        throw Problem("Use init, fingerprint, or sign INPUT.apk OUTPUT.apk EXPECTED_CERT_SHA256")
    }
    let tools = sdk + "/build-tools/35.0.0/"
    let keytool = java + "/bin/keytool"
    let dir = fileManager.temporaryDirectory.appendingPathComponent("localscribe-sign-" + UUID().uuidString)
    try fileManager.createDirectory(at: dir, withIntermediateDirectories: false,
                                    attributes: [.posixPermissions: 0o700])
    defer { try? fileManager.removeItem(at: dir) }
    let store = dir.appendingPathComponent("local.p12")
    let signing = arguments[0] == "sign"
    if signing {
        let badge = String(decoding: try call(tools + "aapt", ["dump","badging",arguments[1]]), as: UTF8.self)
        guard badge.hasPrefix("package: name='org.localscribe.keyboard' "),
              badge.contains("-preview."), !badge.contains("application-debuggable"),
              !badge.contains("android.permission.INTERNET"),
              !fileManager.fileExists(atPath: arguments[2]) else {
            throw Problem("Expected a LocalScribe offline preview and a new destination")
        }
    }
    let material: SigningMaterial
    if arguments == ["init"] {
        material = try create(keytool, store)
    } else {
        guard let saved = try load() else { throw Problem("Preview signing identity missing, refusing to rotate it") }
        material = saved
        try saved.container.write(to: store, options: .withoutOverwriting)
    }
    let cert = try call(keytool, ["-exportcert","-keystore",store.path,"-storetype","PKCS12","-alias",alias],
                        input: material.passphrase + "\n")
    guard !cert.isEmpty else { throw Problem("Missing public certificate") }
    let fingerprint = SHA256.hash(data: cert).map { String(format: "%02x", $0) }.joined()
    if signing {
        guard fingerprint == arguments[3].lowercased() else { throw Problem("Unexpected preview certificate") }
        let signed = dir.appendingPathComponent("signed.apk")
        _ = try call(tools + "apksigner", ["sign","--ks",store.path,"--ks-type","PKCS12",
                "--ks-key-alias",alias,"--ks-pass","stdin","--v4-signing-enabled","false",
                "--out",signed.path,arguments[1]], input: material.passphrase + "\n")
        let report = try call(tools + "apksigner", ["verify","--print-certs",signed.path])
        let digests = String(decoding: report, as: UTF8.self).split(separator: "\n").filter {
            $0.contains("certificate SHA-256 digest:")
        }
        guard digests.count == 1, digests[0].hasSuffix(fingerprint) else { throw Problem("Signer mismatch") }
        _ = try call(tools + "zipalign", ["-c","-P","16","4",signed.path])
        try fileManager.copyItem(at: signed, to: URL(fileURLWithPath: arguments[2]))
    }
    print(fingerprint)
}

do { try run() }
catch let error as Problem { fputs(error.description + "\n", stderr); exit(1) }
catch { fputs("Preview signing failed. Check the tool paths and local permissions.\n", stderr); exit(1) }
