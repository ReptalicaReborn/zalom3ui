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
    /// The name of a row's coordinates.
    nonisolated static let row = "row"
}

/// The rows of a conversation, the newest at the bottom.
///
/// This is a table that stands on its head, with every row turned back around: its first row is the newest message. Older
/// messages are added at its end, so what is on screen stays where it is. (SwiftUI's lazy stacks guess the height of rows
/// they haven't shown yet, and jump.)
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
            table.verticalScrollIndicatorInsets = UIEdgeInsets(top: covered.bottom, left: 0, bottom: covered.top + Self.extra, right: 0)
            // The message above the text field stays there, unless a finger is moving the messages.
            if !table.isTracking, !table.isDecelerating {
                let last = table.contentSize.height + table.contentInset.bottom - table.bounds.height
                table.contentOffset.y = max(newestOffset, min(offset, last))
            }
        }
    }

    private let scroll: ChatScroll
    let table = UITableView()
    private let spinner = UIActivityIndicatorView()
    /// What the table shows, by id.
    private var rows: [String: ChatRow] = [:]
    private(set) lazy var source = UITableViewDiffableDataSource<Int, String>(tableView: table) { [unowned self] _, path, id in
        cell(id, at: path)
    }

    private static let cell = "cell"
    private static let upsideDown = CGAffineTransform(scaleX: 1, y: -1)
    /// How far the table reaches beyond the top of the screen. When the keyboard opens, the rows that it pushes out there
    /// would otherwise vanish before they have left.
    private static let extra: CGFloat = 400

    init(scroll: ChatScroll) {
        self.scroll = scroll
        super.init(frame: .zero)
        clipsToBounds = true
        table.transform = Self.upsideDown
        table.delegate = self
        table.register(UITableViewCell.self, forCellReuseIdentifier: Self.cell)
        table.backgroundColor = .clear
        table.separatorStyle = .none
        table.allowsSelection = false
        table.estimatedRowHeight = 60
        table.sectionHeaderTopPadding = 0
        table.contentInsetAdjustmentBehavior = .never
        table.keyboardDismissMode = .interactive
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
    }

    @available(*, unavailable)
    required init?(coder: NSCoder) { fatalError("Not used in a storyboard") }

    override func layoutSubviews() {
        super.layoutSubviews()
        // Not `frame`, which means nothing for a view that is turned.
        let size = CGSize(width: bounds.width, height: bounds.height + Self.extra)
        if table.bounds.size != size { table.bounds.size = size }
        table.center = CGPoint(x: bounds.midX, y: (bounds.height - Self.extra) / 2)
    }

    // MARK: Rows

    /// Shows `new`, oldest first.
    func show(_ new: [ChatRow]) {
        // The newest first, and no row twice: the table would crash.
        var ids = Set<String>()
        let new = new.reversed().filter { ids.insert($0.id).inserted }
        let old = source.snapshot().itemIdentifiers
        let changed = new.filter { row in rows[row.id].map { $0 != row } ?? false }.map(\.id)
        guard new.map(\.id) != old || !changed.isEmpty else { return }

        let wasAtNewest = isAtNewest
        let hasNewest = new.first.map { rows[$0.id] == nil } ?? false
        let isMine = if case .queued? = new.first { true } else { false }
        // My message comes back from Zalo and takes the place of its copy: that shouldn't be seen.
        let isSwap = old.contains { id in
            if case .queued? = rows[id] { !ids.contains(id) } else { false }
        }
        // What the user is reading further up stays in its place.
        let fixed = wasAtNewest ? nil : table.indexPathsForVisibleRows?.first { ids.contains(old[$0.row]) }
        let position = fixed.map { table.rectForRow(at: $0).minY - table.contentOffset.y }

        rows = Dictionary(uniqueKeysWithValues: new.map { ($0.id, $0) })
        var snapshot = NSDiffableDataSourceSnapshot<Int, String>()
        snapshot.appendSections([0])
        snapshot.appendItems(new.map(\.id))
        snapshot.reconfigureItems(changed)
        source.apply(snapshot, animatingDifferences: wasAtNewest && !old.isEmpty && !isSwap)

        if let fixed, let position, let path = source.indexPath(for: old[fixed.row]) {
            table.layoutIfNeeded()
            table.contentOffset.y = table.rectForRow(at: path).minY - position
        }
        if hasNewest, isMine || wasAtNewest, !old.isEmpty, !table.isTracking { scroll(to: .newest) }
    }

    private func cell(_ id: String, at path: IndexPath) -> UITableViewCell {
        let cell = table.dequeueReusableCell(withIdentifier: Self.cell, for: path)
        cell.transform = Self.upsideDown
        cell.backgroundConfiguration = .clear()
        if let row = rows[id], let view = content?(row) {
            // With its own id, or a reused cell would show the picture of the row it had before.
            cell.contentConfiguration = UIHostingConfiguration { view.id(id) }.margins(.all, 0).minSize(width: 0, height: 0)
        }
        return cell
    }

    func tableView(_ tableView: UITableView, willDisplay cell: UITableViewCell, forRowAt path: IndexPath) {
        // Loads the next page before the user gets there.
        if hasOlder, path.row >= rows.count - 6 { loadOlder?() }
    }

    // MARK: Scrolling

    private var newestOffset: CGFloat { -table.contentInset.top }
    private var isAtNewest: Bool { table.contentOffset.y < newestOffset + 40 }

    func scrollViewDidScroll(_ scrollView: UIScrollView) {
        guard isAtNewest != scroll.isAtNewest else { return }
        // Later, because an update of the SwiftUI views can be what scrolls.
        Task { scroll.isAtNewest = isAtNewest }
    }

    /// False if that row isn't in the table yet.
    @discardableResult
    func scroll(to target: ChatScroll.Target) -> Bool {
        switch target {
        case .newest:
            table.setContentOffset(CGPoint(x: 0, y: newestOffset), animated: true)
        case .message(let id):
            guard let path = source.indexPath(for: id) else { return false }
            if table.indexPathsForVisibleRows?.contains(path) == true {
                table.scrollToRow(at: path, at: .middle, animated: true)
            } else {
                // Twice, because the first time shows how high the rows around it really are.
                for _ in 0..<2 {
                    table.scrollToRow(at: path, at: .middle, animated: false)
                    table.layoutIfNeeded()
                }
            }
        }
        return true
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
        preview(configuration)
    }

    /// Only the bubble, not its whole row.
    private func preview(_ configuration: UIContextMenuConfiguration) -> UITargetedPreview? {
        guard let id = configuration.identifier as? NSString as String?, let bubble = scroll.bubbles[id],
              let path = source.indexPath(for: id), let row = table.cellForRow(at: path)?.contentView else { return nil }
        let parameters = UIPreviewParameters()
        parameters.backgroundColor = .clear
        parameters.visiblePath = UIBezierPath(roundedRect: bubble, cornerRadius: 19)
        // In this view and not in the table, where the preview would be upside down.
        let center = convert(CGPoint(x: row.bounds.midX, y: row.bounds.midY), from: row)
        return UITargetedPreview(view: row, parameters: parameters, target: UIPreviewTarget(container: self, center: center))
    }
}
