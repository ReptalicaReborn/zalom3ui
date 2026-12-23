import SwiftUI

/// Where a conversation is scrolled to.
@MainActor
@Observable
final class ChatScroll {
    enum Target: Equatable {
        case newest
        case message(String)
    }

    /// Where to scroll to, as soon as that row is in the list.
    var target: Target?
    /// Whether the newest message is on screen.
    var isAtNewest = true
    /// A message that stands out for a moment, after scrolling to it.
    var highlightedID: String?

    /// Where each bubble is in its row, for the menu of a long press.
    @ObservationIgnored var bubbles: [String: CGRect] = [:]
    /// And its reactions, if it has any.
    @ObservationIgnored var reactions: [String: CGRect] = [:]
    /// The name of a row's coordinates.
    nonisolated static let row = "row"
}

extension EnvironmentValues {
    /// Set for views that are only measured and never shown: they load nothing and play nothing.
    @Entry var isOnlyMeasured = false
}

/// The rows of a conversation, the newest at the bottom.
///
/// This is a table that stands on its head, with every row turned back around: its first row is the newest message. Older
/// messages are added at its end, so what is on screen stays where it is, and every row is measured before it is shown.
/// (SwiftUI's lazy stacks guess the height of rows they haven't shown yet, and jump.)
struct MessageTable: UIViewRepresentable {
    /// Oldest first.
    var rows: [ChatRow]
    var hasOlder: Bool
    /// What the bars and the keyboard cover.
    var covered: EdgeInsets
    var scroll: ChatScroll
    var target: ChatScroll.Target?
    var loadOlder: () -> Void
    var menu: (ChatMessage) -> UIMenu
    var content: (ChatRow) -> ChatRowView

    func makeUIView(context: Context) -> MessageTableView { MessageTableView(scroll: scroll) }

    func updateUIView(_ view: MessageTableView, context: Context) {
        view.loadOlder = loadOlder
        view.menu = menu
        view.content = content
        view.hasOlder = hasOlder
        let covered = UIEdgeInsets(top: covered.top, left: 0, bottom: covered.bottom, right: 0)
        // Moves with the keyboard.
        if view.window == nil {
            UIView.performWithoutAnimation { view.covered = covered }
        } else if #available(iOS 18, *) {
            context.animate { view.covered = covered }
        } else {
            UIView.animate(withDuration: context.transaction.animation == nil ? 0 : 0.25) { view.covered = covered }
        }
        view.show(rows)
        if let target, view.scroll(to: target) {
            Task { scroll.target = nil }
        }
    }
}

final class MessageTableView: UIView, UITableViewDelegate {
    var content: ((ChatRow) -> ChatRowView)?
    var menu: ((ChatMessage) -> UIMenu)?
    var loadOlder: (() -> Void)?

    var hasOlder = false {
        didSet {
            if hasOlder != oldValue { table.tableFooterView = hasOlder ? spinner : nil }
        }
    }

    /// What the bars and the keyboard cover.
    var covered = UIEdgeInsets.zero {
        didSet {
            guard covered != oldValue else { return }
            let insets = UIEdgeInsets(top: covered.bottom + 8, left: 0, bottom: covered.top + 8 + Self.extra, right: 0)
            let offset = table.contentOffset.y - (insets.top - table.contentInset.top)
            table.contentInset = insets
            table.verticalScrollIndicatorInsets.top = covered.bottom
            table.verticalScrollIndicatorInsets.bottom = covered.top + Self.extra
            if isGoingToNewest {
                scroll(to: .newest)
            } else if !table.isTracking, !table.isDecelerating {
                // The message above the text field stays there, unless a finger is moving the messages.
                let last = table.contentSize.height + table.contentInset.bottom - table.bounds.height
                table.contentOffset.y = max(newestOffset, min(offset, last))
            }
        }
    }

    private let scroll: ChatScroll
    let table = UITableView()
    private let spinner = UIActivityIndicatorView()
    private(set) lazy var source = UITableViewDiffableDataSource<Int, String>(tableView: table) { [unowned self] _, path, id in
        cell(id, at: path)
    }
    /// What the table shows, by id.
    private var rows: [String: ChatRow] = [:]
    /// How high these rows are, once they were measured. No row changes its height by itself.
    private var heights: [String: CGFloat] = [:]
    /// Measures rows and is never on screen.
    private let ruler = RowCell(style: .default, reuseIdentifier: nil)
    private var isGoingToNewest = false
    /// The messages that a menu has lifted out of their rows. Those rows keep their height, or it would look as if the message
    /// jumped when it is put back.
    private var lifted: Set<String> = []

    private static let cell = "cell"
    private static let upsideDown = CGAffineTransform(scaleX: 1, y: -1)
    /// The height of rows that weren't needed yet, for the scroll bar.
    private static let guess: CGFloat = 60
    /// How far the table reaches beyond the top of the screen. When the keyboard opens, the rows that it pushes out there
    /// would otherwise vanish before they have left.
    private static let extra: CGFloat = 400

    init(scroll: ChatScroll) {
        self.scroll = scroll
        super.init(frame: .zero)
        clipsToBounds = true
        table.transform = Self.upsideDown
        table.delegate = self
        table.register(RowCell.self, forCellReuseIdentifier: Self.cell)
        table.backgroundColor = .clear
        table.separatorStyle = .none
        table.allowsSelection = false
        table.sectionHeaderTopPadding = 0
        table.contentInsetAdjustmentBehavior = .never
        table.alwaysBounceVertical = true
        // It would scroll down.
        table.scrollsToTop = false
        if #available(iOS 26, *) {
            // They would be at the wrong ends.
            table.topEdgeEffect.isHidden = true
            table.bottomEdgeEffect.isHidden = true
        }
        source.defaultRowAnimation = .fade
        spinner.frame.size.height = 56
        spinner.startAnimating()
        addSubview(table)
        registerForTraitChanges([UITraitPreferredContentSizeCategory.self]) { (view: MessageTableView, _: UITraitCollection) in
            view.measureAgain {}
        }
    }

    @available(*, unavailable)
    required init?(coder: NSCoder) { fatalError("Not used in a storyboard") }

    override func layoutSubviews() {
        super.layoutSubviews()
        // Not `frame`, which means nothing for a view that is turned.
        let size = CGSize(width: bounds.width, height: bounds.height + Self.extra)
        if table.bounds.width != size.width {
            measureAgain { table.bounds.size = size }
        } else if table.bounds.height != size.height {
            table.bounds.size = size
        }
        table.center = CGPoint(x: bounds.midX, y: (bounds.height - Self.extra) / 2)
    }

    // MARK: Rows

    /// Shows `new`, oldest first.
    func show(_ new: [ChatRow]) {
        // The newest first, and no row twice: the table would crash.
        var ids = Set<String>()
        let new = new.reversed().filter { ids.insert($0.id).inserted }
        let old = source.snapshot().itemIdentifiers
        let fresh = Set(new.filter { rows[$0.id] != $0 }.map(\.id))
        guard new.map(\.id) != old || !fresh.isEmpty else { return }

        let isAtNewest = isAtNewest
        let changed = fresh.filter { rows[$0] != nil }
        let hasNewest = new.first.map { rows[$0.id] == nil } ?? false
        let isMine = if case .queued? = new.first { true } else { false }
        // My message comes back from Zalo and takes the place of its copy: that shouldn't be seen.
        let isSwap = old.contains { id in
            if case .queued? = rows[id] { !ids.contains(id) } else { false }
        }
        let place = isGoingToNewest ? nil : findPlace { ids.contains($0) }

        rows = Dictionary(uniqueKeysWithValues: new.map { ($0.id, $0) })
        for id in fresh.subtracting(lifted) { heights[id] = nil }
        if let place { measure(upTo: place.id, in: new.map(\.id)) }
        var snapshot = NSDiffableDataSourceSnapshot<Int, String>()
        snapshot.appendSections([0])
        snapshot.appendItems(new.map(\.id))
        snapshot.reconfigureItems(Array(changed))
        let isAnimated = isAtNewest && !old.isEmpty && !isSwap
        let apply = { [self] in
            source.apply(snapshot, animatingDifferences: isAnimated)
            // The table asks for the heights again.
            if !changed.isEmpty { table.performBatchUpdates(nil) }
        }
        if isAnimated { apply() } else { UIView.performWithoutAnimation(apply) }
        if let place { keep(place) }
        if isGoingToNewest || (hasNewest && (isMine || isAtNewest)), !old.isEmpty, !table.isTracking { scroll(to: .newest) }
    }

    /// The lowest row on screen and how far it is from the bottom, while the user reads further up.
    private func findPlace(where isCandidate: (String) -> Bool = { _ in true }) -> (id: String, distance: CGFloat)? {
        guard !isAtNewest else { return nil }
        for path in (table.indexPathsForVisibleRows ?? []).sorted() {
            if let id = source.itemIdentifier(for: path), isCandidate(id) {
                return (id, table.rectForRow(at: path).minY - table.contentOffset.y)
            }
        }
        return nil
    }

    /// Scrolls so that a row is where it was before the table changed.
    private func keep(_ place: (id: String, distance: CGFloat)) {
        guard let path = source.indexPath(for: place.id) else { return }
        table.layoutIfNeeded()
        let offset = table.rectForRow(at: path).minY - place.distance
        if abs(offset - table.contentOffset.y) > 0.1 { table.contentOffset.y = offset }
    }

    private func cell(_ id: String, at path: IndexPath) -> UITableViewCell {
        let cell = table.dequeueReusableCell(withIdentifier: Self.cell, for: path)
        cell.transform = Self.upsideDown
        if let row = rows[id], let cell = cell as? RowCell {
            cell.content = rowContent(row)
            if !lifted.contains(id) { cell.putBack() }
        }
        return cell
    }

    private func rowContent(_ row: ChatRow) -> RowContent {
        RowContent(view: content?(row), textSize: DynamicTypeSize(traitCollection.preferredContentSizeCategory) ?? .large)
    }

    func tableView(_ tableView: UITableView, willDisplay cell: UITableViewCell, forRowAt path: IndexPath) {
        // Loads the next page before the user gets there.
        if hasOlder, path.row >= rows.count - 6 { loadOlder?() }
    }

    // MARK: Heights

    func tableView(_ tableView: UITableView, estimatedHeightForRowAt path: IndexPath) -> CGFloat {
        source.itemIdentifier(for: path).flatMap { heights[$0] } ?? Self.guess
    }

    func tableView(_ tableView: UITableView, heightForRowAt path: IndexPath) -> CGFloat {
        source.itemIdentifier(for: path).flatMap { rows[$0] }.map(height) ?? Self.guess
    }

    private func height(of row: ChatRow) -> CGFloat {
        if let known = heights[row.id] { return known }
        guard table.bounds.width > 0 else { return Self.guess }
        let height = ruler.height(of: rowContent(row), width: table.bounds.width)
        heights[row.id] = height
        return height
    }

    /// Measures a row and those below it. If that only happened when they scroll into view, they would move the others.
    private func measure(upTo id: String, in ids: [String]) {
        guard let end = ids.firstIndex(of: id) else { return }
        // Not all of a long way, which would take seconds.
        for row in ids[...end].suffix(150).compactMap({ rows[$0] }) { _ = height(of: row) }
    }

    /// Makes a change after which every row has another height.
    private func measureAgain(_ change: () -> Void) {
        let place = findPlace()
        change()
        heights = [:]
        let snapshot = source.snapshot()
        if let place { measure(upTo: place.id, in: snapshot.itemIdentifiers) }
        source.applySnapshotUsingReloadData(snapshot)
        if let place { keep(place) } else { table.contentOffset.y = newestOffset }
    }

    // MARK: Scrolling

    private var newestOffset: CGFloat { -table.contentInset.top }
    private var isAtNewest: Bool { table.contentOffset.y < newestOffset + 40 }

    /// False if that row isn't in the table yet.
    @discardableResult
    func scroll(to target: ChatScroll.Target) -> Bool {
        isGoingToNewest = false
        switch target {
        case .newest:
            // Only the last part of a long way is animated, or every row on it would have to be made.
            let start = newestOffset + 1.5 * table.bounds.height
            if table.contentOffset.y > start {
                table.contentOffset.y = start
                table.layoutIfNeeded()
            }
            guard abs(table.contentOffset.y - newestOffset) > 1 else { break }
            isGoingToNewest = true
            table.setContentOffset(CGPoint(x: 0, y: newestOffset), animated: true)
        case .message(let id):
            guard let path = source.indexPath(for: id) else { return false }
            if table.indexPathsForVisibleRows?.contains(path) == true {
                table.scrollToRow(at: path, at: .middle, animated: true)
            } else {
                measure(upTo: id, in: source.snapshot().itemIdentifiers)
                // The table asks for the heights again.
                UIView.performWithoutAnimation { table.performBatchUpdates(nil) }
                table.scrollToRow(at: path, at: .middle, animated: false)
                table.layoutIfNeeded()
            }
        }
        return true
    }

    func scrollViewDidScroll(_ scrollView: UIScrollView) {
        guard isAtNewest != scroll.isAtNewest else { return }
        // Later, because an update of the SwiftUI views can be what scrolls.
        Task { scroll.isAtNewest = isAtNewest }
    }

    func scrollViewWillBeginDragging(_ scrollView: UIScrollView) {
        isGoingToNewest = false
    }

    /// Dragging the messages down into the keyboard closes it. UIKit could move it with the finger, but SwiftUI would
    /// leave the message field where it was until the finger lets go.
    func scrollViewWillEndDragging(
        _ scrollView: UIScrollView, withVelocity velocity: CGPoint, targetContentOffset: UnsafeMutablePointer<CGPoint>
    ) {
        let finger = scrollView.panGestureRecognizer.location(in: self)
        if finger.y > bounds.height - covered.bottom { window?.endEditing(true) }
    }

    func scrollViewDidEndScrollingAnimation(_ scrollView: UIScrollView) {
        // It is not there yet when rows on the way were higher than guessed.
        if isGoingToNewest { scroll(to: .newest) }
    }

    // MARK: Long press

    func tableView(
        _ tableView: UITableView, contextMenuConfigurationForRowAt path: IndexPath, point: CGPoint
    ) -> UIContextMenuConfiguration? {
        guard let id = source.itemIdentifier(for: path), case .message(let message, _, _)? = rows[id],
              let cell = tableView.cellForRow(at: path), let menu,
              scroll.bubbles[id]?.contains(cell.contentView.convert(point, from: tableView)) == true else { return nil }
        return UIContextMenuConfiguration(identifier: id as NSString, previewProvider: nil) { _ in menu(message) }
    }

    func tableView(
        _ tableView: UITableView, previewForHighlightingContextMenuWithConfiguration configuration: UIContextMenuConfiguration
    ) -> UITargetedPreview? {
        preview(configuration)
    }

    func tableView(
        _ tableView: UITableView, previewForDismissingContextMenuWithConfiguration configuration: UIContextMenuConfiguration
    ) -> UITargetedPreview? {
        preview(configuration, hasRoom: Self.hasRoom)
    }

    func tableView(
        _ tableView: UITableView, willDisplayContextMenu configuration: UIContextMenuConfiguration,
        animator: (any UIContextMenuInteractionAnimating)?
    ) {
        if let id = configuration.identifier as? String { lifted.insert(id) }
    }

    func tableView(
        _ tableView: UITableView, willEndContextMenuInteraction configuration: UIContextMenuConfiguration,
        animator: (any UIContextMenuInteractionAnimating)?
    ) {
        guard let id = configuration.identifier as? String else { return }
        Self.log("MENU STARTS TO CLOSE")
        guard let animator else { return putBack(id) }
        animator.addCompletion { [weak self] in self?.putBack(id) }
    }

    /// The message is back in its row, which now gets the height it needs.
    private func putBack(_ id: String) {
        Self.log("MENU IS CLOSED")
        lifted.remove(id)
        if let path = source.indexPath(for: id) { (table.cellForRow(at: path) as? RowCell)?.putBack() }
        heights[id] = nil
        // The table asks for the heights again.
        table.performBatchUpdates(nil)
    }

    /// The bubble with its reactions, not its whole row. With `hasRoom`, a first reaction can still be added below it.
    private func preview(_ configuration: UIContextMenuConfiguration, hasRoom: Bool = false) -> UITargetedPreview? {
        guard let id = configuration.identifier as? String, let bubble = scroll.bubbles[id],
              case .message(let message, let isFirst, let isLast)? = rows[id],
              let path = source.indexPath(for: id), let cell = table.cellForRow(at: path) as? RowCell else { return nil }
        var outline = Bubble.shape(isMine: message.isSelf, isFirst: isFirst, isLast: isLast).path(in: bubble), room: CGFloat = 0
        if !message.reactions.isEmpty, let reactions = scroll.reactions[id] {
            outline = outline.union(Capsule().path(in: reactions))
        } else if hasRoom {
            room = UIFont.preferredFont(forTextStyle: .caption1).lineHeight
        }
        // As much above as below, so that the middle stays where it is.
        let part = outline.boundingRect.insetBy(dx: 0, dy: -room)
        cell.lift(part)
        outline = outline.offsetBy(dx: -part.minX, dy: -part.minY)
        let parameters = UIPreviewParameters()
        parameters.backgroundColor = .clear
        if #available(iOS 26, *), Self.isRounded {
            // It leaves the chat bright inside the path. Of any other shape it takes the outer rectangle.
            parameters.visiblePath = UIBezierPath(roundedRect: cell.lifted.bounds, cornerRadius: 19)
            if Self.isCompound, !message.reactions.isEmpty, let reactions = scroll.reactions[id] {
                let path = UIBezierPath(roundedRect: bubble.offsetBy(dx: -part.minX, dy: -part.minY), cornerRadius: 19)
                path.append(UIBezierPath(
                    roundedRect: reactions.offsetBy(dx: -part.minX, dy: -part.minY), cornerRadius: reactions.height / 2
                ))
                parameters.visiblePath = path
            }
        } else if room > 0 {
            parameters.visiblePath = UIBezierPath(rect: cell.lifted.bounds)
            parameters.shadowPath = UIBezierPath(cgPath: outline.cgPath)
        } else {
            parameters.visiblePath = UIBezierPath(cgPath: outline.cgPath)
        }
        // In this view and not in the table, where the preview would be upside down.
        let target = UIPreviewTarget(container: self, center: convert(CGPoint(x: part.midX, y: part.midY), from: cell.contentView))
        return UITargetedPreview(view: cell.lifted, parameters: parameters, target: target)
    }

    // TEMPORARY, only to measure.
    static var log: (String) -> Void = { _ in }
    static var hasRoom = true
    static var isRounded = true
    static var isCompound = false
}

/// What a cell shows.
private struct RowContent: View {
    var view: ChatRowView?
    var textSize = DynamicTypeSize.large
    var isOnlyMeasured = false

    var body: some View {
        if let view {
            view
                // With its own id, or a reused cell would show the picture of the row it had before.
                .id(view.row.id)
                .fixedSize(horizontal: false, vertical: true)
                // At the top, also while a menu keeps the row lower or higher than this.
                .frame(minHeight: isOnlyMeasured ? nil : 0, maxHeight: isOnlyMeasured ? nil : .infinity, alignment: .top)
                .dynamicTypeSize(textSize)
                .environment(\.isOnlyMeasured, isOnlyMeasured)
        }
    }
}

/// A cell with a SwiftUI view. `UIHostingConfiguration` would be less code, but it adds the screen's safe area to rows near
/// the edges.
private final class RowCell: UITableViewCell {
    var content: RowContent {
        get { host.rootView }
        set { host.rootView = newValue }
    }

    private let host = UIHostingController(rootView: RowContent())
    /// The view around it. It is as large as the row, or as the part of it that a menu lifts: iOS 26 puts any other part in
    /// the wrong place.
    let lifted = UIView()

    /// The table clips a row while it changes its height, which would cut off a new reaction.
    override var clipsToBounds: Bool {
        get { super.clipsToBounds }
        set {}
    }

    override init(style: UITableViewCell.CellStyle, reuseIdentifier: String?) {
        super.init(style: style, reuseIdentifier: reuseIdentifier)
        backgroundConfiguration = .clear()
        host.safeAreaRegions = []
        host.view.backgroundColor = .clear
        for view in [lifted, host.view!] { view.autoresizingMask = [.flexibleWidth, .flexibleHeight] }
        lifted.addSubview(host.view)
        contentView.addSubview(lifted)
        putBack()
    }

    /// What the cell shows stays where it is.
    func lift(_ part: CGRect) {
        lifted.frame = part
        host.view.frame = contentView.bounds.offsetBy(dx: -part.minX, dy: -part.minY)
    }

    func putBack() { lift(contentView.bounds) }
    @available(*, unavailable)
    required init?(coder: NSCoder) { fatalError("Not used in a storyboard") }

    /// How high a cell this wide has to be for `content`.
    func height(of content: RowContent, width: CGFloat) -> CGFloat {
        var content = content
        content.isOnlyMeasured = true
        host.rootView = content
        let height = host.sizeThatFits(in: CGSize(width: width, height: UIView.layoutFittingExpandedSize.height)).height
        // Whole pixels, so that the table doesn't round it.
        let scale = max(1, traitCollection.displayScale)
        return (height * scale).rounded(.up) / scale
    }
}
