@main
struct DraftCheck {
    static func main() {
        var drafts = RecentDrafts()
        drafts.note("ignored")
        precondition(drafts.entries.isEmpty)
        drafts.enabled = true
        drafts.note("周四 10:30")
        drafts.note("周五开会")
        drafts.note("周五开会")
        precondition(drafts.previous(to: "周五开会") == "周四 10:30")
        let corrected = "周五 10:30，改到 A 栋。"
        let selected = drafts.restore("周四 10:30", replacing: corrected)
        precondition(selected == "周四 10:30")
        precondition(drafts.previous(to: selected!) == corrected)
        precondition(drafts.entries.count == 3)
        for i in 1...11 { drafts.note("Draft \(i)") }
        precondition(drafts.entries.count == 10 && drafts.entries.last == "Draft 2")
        let expired = drafts.restore("Draft 1", replacing: "do not store")
        precondition(expired == nil && !drafts.entries.contains("do not store"))
        let last = drafts.restore("Draft 2", replacing: "new changes")
        precondition(last == "Draft 2" && drafts.entries.count == 10)
        precondition(drafts.previous(to: "Draft 2") == "new changes")
        drafts.clear()
        precondition(drafts.entries.isEmpty && drafts.enabled)
        let stale = drafts.restore("Draft 2", replacing: "")
        precondition(stale == nil)
        drafts.note("volatile")
        drafts.enabled = false
        drafts.enabled = true
        precondition(drafts.previous(to: "") == nil)
        print("Draft recovery, opt-in, eviction and clear checks passed")
    }
}
