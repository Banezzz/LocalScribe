import Foundation

@main
struct Interoperability {
    static func main() async throws {
        guard let endpoint = readLine(), let credential = readLine(), let phrase = readLine() else {
            throw Failure("No local test endpoint")
        }
        let profile = SyncRules(dictionary: "示例词典\nGit Hub=>GitHub", style: "短句")
        let (_, first) = try await SyncRules.transfer(endpoint, credential, phrase, profile, nil)
        let (download, readVersion) = try await SyncRules.transfer(endpoint, credential, phrase, nil, nil)
        guard first == readVersion && download?.dictionary == profile.dictionary &&
              download?.style == profile.style else { throw Failure("Different profile received") }
        let (_, next) = try await SyncRules.transfer(endpoint, credential, phrase,
                                                   SyncRules(dictionary: "", style: ""), first)
        precondition(first != next)
        var conflict = false
        do {
            _ = try await SyncRules.transfer(endpoint, credential, phrase, profile, first)
        } catch let failure as Failure {
            conflict = failure.message.contains("未覆盖")
        }
        precondition(conflict)
        let (empty, latest) = try await SyncRules.transfer(endpoint, credential, phrase, nil, nil)
        precondition(latest == next && empty?.dictionary == "" && empty?.style == "")
        print("Encrypted settings, empty profile and conditional updates passed")
    }
}
