import Foundation

/// The people and messages of `SampleCore`. Everyone here is made up.
enum SampleChats {
    struct Chat: Sendable {
        var summary: ThreadSummary
        var details: ThreadDetails
        /// Oldest first.
        var messages: [ChatMessage] { didSet { summary.lastMessage = messages.last } }
    }

    struct Person: Sendable {
        var id: String
        var name: String
    }

    static let me = Person(id: "100", name: "An Nguyễn")
    static let status = SessionStatus(state: .ready, ownId: me.id, ownName: me.name)
    static let replies = ["Tuyệt quá 🎉", "Haha đúng rồi 😄", "Ok, hẹn gặp cậu nhé!"]

    private static let minhAnh = Person(id: "201", name: "Minh Anh")
    private static let ducHuy = Person(id: "202", name: "Đức Huy")
    private static let thaoVy = Person(id: "203", name: "Thảo Vy")
    private static let mom = Person(id: "204", name: "Mẹ")
    private static let james = Person(id: "205", name: "James Carter")
    private static let florist = Person(id: "206", name: "Tiệm hoa Mai")

    static func all(now: Int) -> [Chat] {
        [coffeeGroup(now), minhAnhChat(now), momChat(now), projectGroup(now), jamesChat(now), floristChat(now), vyChat(now)]
    }

    private static let minute = 60_000
    private static let hour = 60 * minute
    private static let day = 24 * hour

    /// Collects a chat's messages. `ago` is how long before now each one was sent.
    private struct Script {
        var ref: ThreadRef
        var now: Int
        var messages: [ChatMessage] = []

        mutating func add(
            _ sender: Person, _ ago: Int, _ text: String, type: String = "webchat", _ change: (inout ChatMessage) -> Void = { _ in }
        ) {
            let isSelf = sender.id == me.id
            var message = ChatMessage(
                id: "\(ref.id)\(String(format: "%03d", messages.count))", threadId: ref.id, threadKind: ref.kind,
                fromId: sender.id, fromName: sender.name, isSelf: isSelf, ts: now - ago, msgType: type, text: text,
                status: isSelf ? "seen" : nil
            )
            change(&message)
            messages.append(message)
        }

        func chat(_ name: String, unread: Int = 0, pinned: Bool = false, muted: Bool = false, official: Bool = false,
                  details: ThreadDetails = ThreadDetails()) -> Chat {
            Chat(
                summary: ThreadSummary(
                    threadId: ref.id, kind: ref.kind, name: name, lastMessage: messages.last, unread: unread, pinned: pinned,
                    mutedUntil: muted ? -1 : nil, isOfficialAccount: official
                ),
                details: details, messages: messages
            )
        }
    }

    /// A picture or sound that comes with the app, see `SampleMedia`.
    private static func file(_ name: String) -> String { "https://\(SampleMedia.host)/\(name)" }

    private static func members(_ people: Person...) -> ThreadDetails {
        ThreadDetails(members: people.map { .init(id: $0.id, name: $0.name) })
    }

    private static func coffeeGroup(_ now: Int) -> Chat {
        var s = Script(ref: ThreadRef(kind: .group, id: "301"), now: now)
        s.add(minhAnh, day + 3 * hour, "Minh Anh đã tham gia nhóm", type: "group.event")
        s.add(ducHuy, 58 * minute, "Thứ Bảy này mọi người rảnh không?")
        s.add(ducHuy, 57 * minute, "Mình biết một quán mới ở Tây Hồ, view đẹp lắm")
        s.add(thaoVy, 51 * minute, "Có! Mấy giờ?")
        s.add(me, 49 * minute, "9 giờ sáng được không?") {
            $0.seenCount = 3
            $0.reactions = [Reaction(key: "like", emoji: "👍", count: 2), Reaction(key: "heart", emoji: "❤️", count: 1)]
        }
        s.add(thaoVy, 48 * minute, "[Sticker]", type: "chat.sticker") {
            $0.attachment = Attachment(kind: "sticker", thumb: file("sample-sticker.png"))
        }
        s.add(ducHuy, 40 * minute, "[Poll] Mình đi quán nào?", type: "group.poll") {
            $0.attachment = Attachment(kind: "poll", title: "Mình đi quán nào?", poll: .init(pollId: 1, question: "Mình đi quán nào?"))
        }
        s.add(thaoVy, 12 * minute, "Quán Tây Hồ nhé, gần nhà mình 😆")
        s.add(minhAnh, 4 * minute, "@An Nguyễn nhớ mang máy ảnh nhé 📸") {
            $0.mentions = [Mention(uid: me.id, pos: 0, len: 10)]
            $0.mentionsMe = true
        }
        return s.chat("Cà phê cuối tuần ☕️", unread: 2, pinned: true, details: members(me, minhAnh, ducHuy, thaoVy))
    }

    private static func minhAnhChat(_ now: Int) -> Chat {
        var s = Script(ref: ThreadRef(kind: .user, id: minhAnh.id), now: now)
        // Enough older messages to load a second page when scrolling up.
        let earlier = [
            (minhAnh, "Cuối tuần này cậu làm gì?"), (me, "Chắc mình ở nhà đọc sách thôi"), (minhAnh, "Đi xem phim không?"),
            (me, "Phim gì thế?"), (minhAnh, "Phim hài mới ra tuần trước, ai cũng khen"), (me, "Nghe được đấy 👌"),
            (minhAnh, "Mình đặt vé nhé"), (me, "Ok, mình mời bắp rang 🍿"),
        ]
        for index in 0..<40 {
            let (sender, text) = earlier[index % earlier.count]
            s.add(sender, 6 * day - (index / earlier.count) * day - (index % earlier.count) * 3 * minute, text)
        }
        s.add(minhAnh, 47 * minute, "Cậu đến Đà Nẵng chưa?")
        s.add(me, 41 * minute, "[Photo]", type: "chat.photo") {
            $0.attachment = Attachment(kind: "photo", title: "Vừa tới nơi! 🌊", href: file("sample-beach.jpg"), width: 1200, height: 900)
            $0.reactions = [Reaction(key: "heart", emoji: "❤️", count: 1)]
        }
        s.add(minhAnh, 39 * minute, "Đẹp quá 😍 nước có lạnh không?")
        s.add(me, 38 * minute, "Không, ấm lắm. Sáng mai mình đi lặn") {
            $0.quote = Quote(msgId: "201042", fromId: minhAnh.id, fromName: minhAnh.name, text: "Đẹp quá 😍 nước có lạnh không?")
        }
        s.add(minhAnh, 33 * minute, "[Voice message]", type: "chat.voice") {
            $0.attachment = Attachment(kind: "voice", href: file("sample-voice.m4a"), duration: 6_000)
        }
        s.add(me, 30 * minute, "Haha, tối nay mình gọi cho cậu")
        s.add(minhAnh, 2 * minute, "Gửi thêm ảnh cho mình xem với nhé!")
        return s.chat(minhAnh.name, unread: 1, details: ThreadDetails(lastOnline: now - 2 * minute))
    }

    private static func momChat(_ now: Int) -> Chat {
        var s = Script(ref: ThreadRef(kind: .user, id: mom.id), now: now)
        s.add(mom, 5 * hour, "Con ăn cơm chưa?")
        s.add(me, 5 * hour - 4 * minute, "Con ăn rồi ạ ❤️")
        s.add(mom, 5 * hour - 6 * minute, "[Photo]", type: "chat.photo") {
            $0.attachment = Attachment(kind: "photo", title: "Hôm nay mẹ nấu phở", href: file("sample-pho.jpg"), width: 1000, height: 1000)
        }
        s.add(mom, 3 * hour, "[Missed voice call]", type: "chat.call") {
            $0.attachment = Attachment(kind: "call", title: "Missed voice call", call: .init(missed: true))
        }
        return s.chat(mom.name, details: ThreadDetails(lastOnline: now - 3 * hour))
    }

    private static func projectGroup(_ now: Int) -> Chat {
        var s = Script(ref: ThreadRef(kind: .group, id: "302"), now: now)
        s.add(ducHuy, day + 2 * hour, "Mình gửi lại kế hoạch nhé, mọi người xem trước buổi họp")
        s.add(ducHuy, day + 2 * hour - minute, "[File]", type: "share.file") {
            $0.attachment = Attachment(kind: "file", title: "Kế hoạch quý 1.pdf", href: "https://example.com/plan.pdf", size: 2_516_582, fileExt: "pdf")
        }
        s.add(james, day + hour, "Got it, thanks!")
        s.add(james, day + hour - 2 * minute, "https://developer.apple.com/design/", type: "chat.recommended") {
            $0.attachment = Attachment(
                kind: "link", title: "Human Interface Guidelines", description: "Guidance for designing a great experience on any Apple platform.",
                href: "https://developer.apple.com/design/"
            )
        }
        return s.chat("Dự án Hoa Sen", unread: 12, muted: true, details: members(me, ducHuy, james, thaoVy))
    }

    private static func jamesChat(_ now: Int) -> Chat {
        var s = Script(ref: ThreadRef(kind: .user, id: james.id), now: now)
        s.add(james, day + 4 * hour, "Hey! Are we still on for lunch tomorrow?")
        s.add(me, day + 4 * hour - 3 * minute, "Yes! 12:30 at the usual place 🍜")
        s.add(james, day + 4 * hour - 5 * minute, "[Location]", type: "chat.location.new") {
            $0.attachment = Attachment(
                kind: "location", title: "Hoàn Kiếm, Hà Nội", description: "21.0287, 105.8524",
                href: "https://maps.apple.com/?ll=21.0287,105.8524"
            )
        }
        s.add(me, day + 4 * hour - 6 * minute, "Perfect, see you there 👋") { $0.status = "delivered" }
        return s.chat(james.name, details: ThreadDetails(lastOnline: now - day))
    }

    private static func floristChat(_ now: Int) -> Chat {
        var s = Script(ref: ThreadRef(kind: .user, id: florist.id), now: now)
        s.add(florist, 2 * day, "Đơn hàng của bạn đang được giao", type: "chat.webcontent") {
            $0.attachment = Attachment(
                kind: "link", title: "Đơn hàng của bạn đang được giao", description: "Bó hoa hướng dương sẽ đến trước 17:00 hôm nay.",
                href: "https://example.com/order", actionLabel: "Xem đơn hàng"
            )
        }
        return s.chat(florist.name, official: true)
    }

    private static func vyChat(_ now: Int) -> Chat {
        var s = Script(ref: ThreadRef(kind: .user, id: thaoVy.id), now: now)
        s.add(me, 9 * day, "Cảm ơn cậu nhiều nhé!")
        s.add(thaoVy, 9 * day - minute, "") { $0.recalled = true }
        return s.chat(thaoVy.name, details: ThreadDetails(lastOnline: now - 26 * hour))
    }
}
