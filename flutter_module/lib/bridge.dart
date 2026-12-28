import 'dart:convert';

/// Bridge contract between the Kotlin Android shell and the Flutter
/// companion panels. Messages are small JSON objects; see
/// docs/bridge-contract.md. Names and counts only — never UUIDs,
/// network addresses, capability URLs, or the password.
///
/// Since 0.4.0 the panel is embedded in the app. The shell hands
/// it one panel-state map over the `wiccan_sanctuary/panels`
/// method channel (`panels.state`, below): version, grid name,
/// avatar name (null when logged out) and friends counts. The
/// panel asks for it with `getPanelState` and asks to close with
/// `close`; the phone Back button also returns to Panels.
///
/// Since 0.5.0 the panel also fetches the real inventory
/// (fetch fallbacks and stage-specific errors since
/// 0.5.1),
/// read-only, one folder at a time with `getInventoryFolder`:
/// it sends an opaque folder handle (never a UUID) and gets
/// back folder/item names, plain-words types and counts. The
/// shell does the grid fetch; no ID, address or capability URL
/// ever crosses this bridge.
class SanctuaryBridge {
  static const String messagePanelsReady = 'panels.ready';
  static const String messagePanelsShowInventory = 'panels.showInventory';
  static const String messagePanelsShowSettings = 'panels.showSettings';
  static const String messagePanelsState = 'panels.state';

  /// Method channel shared with the Kotlin shell.
  static const String channelName = 'wiccan_sanctuary/panels';

  /// Method the panel calls to ask the shell for panel state.
  static const String methodGetPanelState = 'getPanelState';

  /// Method the panel calls to ask the shell to close it.
  static const String methodClose = 'close';

  /// Method the panel calls to fetch one inventory folder
  /// by opaque handle. Arguments: `folder` (handle, null or
  /// 'root' for the top level) and `retry` (skip the cache).
  static const String methodGetInventoryFolder =
      'getInventoryFolder';

  /// Builds the JSON message Flutter sends when the panels are ready.
  static String buildPanelsReadyMessage() {
    return jsonEncode(<String, String>{'type': messagePanelsReady});
  }

  /// Reads the "type" field of an incoming bridge message, or null.
  /// Bad JSON reads as null instead of throwing.
  static String? readMessageType(String json) {
    final Object? decoded;
    try {
      decoded = jsonDecode(json);
    } on FormatException {
      return null;
    }
    if (decoded is Map<String, Object?>) {
      final Object? type = decoded['type'];
      if (type is String) {
        return type;
      }
    }
    return null;
  }
}

/// Panel state handed over by the Kotlin shell: names and counts
/// only. A null [avatarName] means logged out, so the panel says
/// "Not logged in." Bad or missing values read as logged out
/// instead of throwing, so a bridge hiccup can never crash the
/// panel or show stale profile details.
class PanelState {
  const PanelState({
    required this.version,
    required this.gridName,
    required this.avatarName,
    required this.friendsCount,
    required this.onlineCount,
  });

  /// The logged-out state shown before login and after logout.
  static const PanelState loggedOut = PanelState(
    version: '0.5.1',
    gridName: 'Elysium Isles',
    avatarName: null,
    friendsCount: 0,
    onlineCount: 0,
  );

  final String version;
  final String gridName;

  /// Avatar name when logged in, null when logged out.
  final String? avatarName;
  final int friendsCount;
  final int onlineCount;

  bool get loggedIn => avatarName != null && avatarName!.isNotEmpty;

  /// Plain summary line, matching the Panels tab wording.
  String get summaryLine {
    if (!loggedIn) {
      return 'Not logged in.';
    }
    return 'Signed in as $avatarName on $gridName. '
        '$friendsCount friends, $onlineCount online.';
  }

  /// Reads a state map from the shell. Anything unexpected —
  /// wrong types, negative counts, a blank avatar name — is
  /// treated as logged out rather than shown.
  factory PanelState.fromMap(Object? value) {
    if (value is! Map<Object?, Object?>) {
      return loggedOut;
    }
    final Object? version = value['version'];
    final Object? gridName = value['gridName'];
    final Object? avatarName = value['avatarName'];
    final Object? friendsCount = value['friendsCount'];
    final Object? onlineCount = value['onlineCount'];
    if (avatarName is! String || avatarName.trim().isEmpty) {
      return PanelState(
        version: version is String && version.isNotEmpty
            ? version
            : loggedOut.version,
        gridName: gridName is String && gridName.isNotEmpty
            ? gridName
            : loggedOut.gridName,
        avatarName: null,
        friendsCount: 0,
        onlineCount: 0,
      );
    }
    final int friends =
        friendsCount is int && friendsCount > 0 ? friendsCount : 0;
    int online = onlineCount is int && onlineCount > 0 ? onlineCount : 0;
    if (online > friends) {
      online = friends;
    }
    return PanelState(
      version: version is String && version.isNotEmpty
          ? version
          : loggedOut.version,
      gridName: gridName is String && gridName.isNotEmpty
          ? gridName
          : loggedOut.gridName,
      avatarName: avatarName,
      friendsCount: friends,
      onlineCount: online,
    );
  }
}

/// Settings that live inside the Flutter panel only. They do
/// not change the proven login, chat or friends behaviour.
class PanelSettings {
  const PanelSettings({
    this.largerText = false,
    this.showHelpTips = true,
  });

  /// Bigger text inside this panel.
  final bool largerText;

  /// Plain help tips inside this panel.
  final bool showHelpTips;

  /// Text scale applied to this panel's own text.
  double get textScale => largerText ? 1.3 : 1.0;

  PanelSettings copyWith({bool? largerText, bool? showHelpTips}) {
    return PanelSettings(
      largerText: largerText ?? this.largerText,
      showHelpTips: showHelpTips ?? this.showHelpTips,
    );
  }
}

/// Honest inventory wording: browsing is real but read-only.
const String inventoryReadOnlyWording =
    'Read-only for now: you can look through your inventory, '
    'but not wear, rez, move or delete anything yet.';

/// Shown while a folder fetch is running.
const String inventoryFetchingWording = 'Fetching your inventory…';

/// Shown for a folder with nothing in it.
const String inventoryEmptyFolderWording =
    'This folder is empty.';

/// One subfolder row: display name, opaque handle to open
/// it with, and how many subfolders the login skeleton
/// knows it holds (0 when none or unknown).
class InventoryFolderEntry {
  const InventoryFolderEntry({
    required this.handle,
    required this.name,
    required this.subfolderCount,
  });

  final String handle;
  final String name;
  final int subfolderCount;

  String get subtitle => subfolderCount == 1
      ? 'Folder · 1 folder inside'
      : subfolderCount > 1
          ? 'Folder · $subfolderCount folders inside'
          : 'Folder';
}

/// One item row: display name and plain-words type only.
class InventoryItemEntry {
  const InventoryItemEntry({required this.name, required this.type});

  final String name;
  final String type;
}

/// One fetched folder view from the shell. [isError] views
/// carry a plain [message] and the panel offers Retry.
/// Bad or missing values read as an error view instead of
/// throwing or inventing contents, and any UUID-shaped
/// name is replaced, so identifiers can never be shown
/// even if the shell sent one by mistake.
class InventoryFolderView {
  const InventoryFolderView({
    required this.isError,
    required this.folderName,
    required this.folders,
    required this.items,
    required this.folderCount,
    required this.itemCount,
    required this.shownCount,
    required this.totalCount,
    required this.truncated,
    required this.message,
    this.itemsKnown = true,
    this.note = '',
  });

  factory InventoryFolderView.error(String message) {
    return InventoryFolderView(
      isError: true,
      folderName: '',
      folders: const <InventoryFolderEntry>[],
      items: const <InventoryItemEntry>[],
      folderCount: 0,
      itemCount: 0,
      shownCount: 0,
      totalCount: 0,
      truncated: false,
      message: message,
    );
  }

  final bool isError;
  final String folderName;
  final List<InventoryFolderEntry> folders;
  final List<InventoryItemEntry> items;
  final int folderCount;
  final int itemCount;
  final int shownCount;
  final int totalCount;
  final bool truncated;
  final String message;

  /// False when only folder names were fetched: the item
  /// count is unknown then, never shown as a real zero.
  final bool itemsKnown;

  /// Plain degraded-view note from the shell, or empty.
  final String note;

  bool get isEmpty => folders.isEmpty && items.isEmpty;

  /// Plain counts line, e.g. "3 folders, 12 items".
  String get countsLine {
    final String folderPart =
        folderCount == 1 ? '1 folder' : '$folderCount folders';
    if (!itemsKnown) {
      return folderPart;
    }
    final String itemPart =
        itemCount == 1 ? '1 item' : '$itemCount items';
    return '$folderPart, $itemPart';
  }

  /// Plain truncation note, or null when everything shows.
  String? get truncatedLine => truncated
      ? 'Showing the first $shownCount of $totalCount so '
          'this folder stays quick to open.'
      : null;

  static final RegExp _uuidShape = RegExp(
    r'[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-'
    r'[0-9a-fA-F]{4}-[0-9a-fA-F]{12}',
  );

  static String _cleanName(Object? value, String fallback) {
    if (value is! String) {
      return fallback;
    }
    final String name = value.trim();
    if (name.isEmpty || _uuidShape.hasMatch(name)) {
      return fallback;
    }
    return name;
  }

  static int _cleanCount(Object? value) {
    return value is int && value > 0 ? value : 0;
  }

  factory InventoryFolderView.fromMap(Object? value) {
    if (value is! Map<Object?, Object?>) {
      return InventoryFolderView.error(
        'Could not fetch your inventory from the grid. '
        'Check your connection and tap Retry.',
      );
    }
    if (value['status'] != 'ok') {
      final Object? message = value['message'];
      return InventoryFolderView.error(
        message is String && message.trim().isNotEmpty
            ? message
            : 'Could not fetch your inventory from the grid. '
                'Check your connection and tap Retry.',
      );
    }
    final List<InventoryFolderEntry> folders =
        <InventoryFolderEntry>[];
    final Object? rawFolders = value['folders'];
    if (rawFolders is List<Object?>) {
      for (final Object? raw in rawFolders) {
        if (raw is! Map<Object?, Object?>) {
          continue;
        }
        final Object? handle = raw['handle'];
        if (handle is! String || handle.isEmpty) {
          continue;
        }
        folders.add(
          InventoryFolderEntry(
            handle: handle,
            name: _cleanName(raw['name'], 'Unnamed folder'),
            subfolderCount: _cleanCount(raw['subfolderCount']),
          ),
        );
      }
    }
    final List<InventoryItemEntry> items = <InventoryItemEntry>[];
    final Object? rawItems = value['items'];
    if (rawItems is List<Object?>) {
      for (final Object? raw in rawItems) {
        if (raw is! Map<Object?, Object?>) {
          continue;
        }
        final Object? type = raw['type'];
        items.add(
          InventoryItemEntry(
            name: _cleanName(raw['name'], 'Unnamed item'),
            type: type is String && type.trim().isNotEmpty
                ? type.trim()
                : 'item',
          ),
        );
      }
    }
    return InventoryFolderView(
      isError: false,
      folderName: _cleanName(value['folderName'], 'My Inventory'),
      folders: folders,
      items: items,
      folderCount: _cleanCount(value['folderCount']),
      itemCount: _cleanCount(value['itemCount']),
      shownCount: _cleanCount(value['shownCount']),
      totalCount: _cleanCount(value['totalCount']),
      truncated: value['truncated'] == true,
      message: '',
      itemsKnown: value['itemsKnown'] != false,
      note: value['note'] is String
          ? (value['note']! as String).trim()
          : '',
    );
  }
}
