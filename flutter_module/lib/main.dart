import 'package:flutter/services.dart';
import 'package:material_ui/material_ui.dart';

import 'bridge.dart';

/// Stage 3 Flutter companion panel: inventory and settings,
/// embedded in the app since 0.4.0. Since 0.5.0 it fetches
/// (fallbacks and stage-specific errors since 0.5.1)
/// the real inventory from the grid through the Kotlin
/// shell, read-only, one folder at a time; settings are
/// real but local to this panel only. The shell hands over
/// names, plain-words types and counts only — never UUIDs,
/// network addresses, capability URLs or the password. The
/// panel navigates folders by opaque handle.
void main() {
  runApp(const SanctuaryPanelsApp());
}

/// Fetches one inventory folder view by opaque handle.
/// [retry] skips the shell's cache. Injected by tests.
typedef InventoryLoader = Future<InventoryFolderView> Function(
  String? handle,
  bool retry,
);

class SanctuaryPanelsApp extends StatelessWidget {
  const SanctuaryPanelsApp({
    super.key,
    this.initialState,
    this.onClose,
    this.inventoryLoader,
  });

  /// State injected by tests. When null, the panel asks the
  /// Kotlin shell over the method channel and shows
  /// "Not logged in." until (and unless) it answers.
  final PanelState? initialState;

  /// Close handler injected by tests. When null, Close asks
  /// the Kotlin shell to finish the panel activity.
  final VoidCallback? onClose;

  /// Inventory loader injected by tests. When null, folders
  /// are fetched from the Kotlin shell over the channel.
  final InventoryLoader? inventoryLoader;

  @override
  Widget build(BuildContext context) {
    return MaterialApp(
      title: 'Wiccan Sanctuary Panels',
      theme: ThemeData.dark(useMaterial3: true),
      home: InventorySettingsPanel(
        initialState: initialState,
        onClose: onClose,
        inventoryLoader: inventoryLoader,
      ),
    );
  }
}

class InventorySettingsPanel extends StatefulWidget {
  const InventorySettingsPanel({
    super.key,
    this.initialState,
    this.onClose,
    this.inventoryLoader,
  });

  final PanelState? initialState;
  final VoidCallback? onClose;
  final InventoryLoader? inventoryLoader;

  @override
  State<InventorySettingsPanel> createState() =>
      _InventorySettingsPanelState();
}

/// One level of folder navigation: where we are, and the
/// name to show on the way back.
class _FolderLevel {
  const _FolderLevel(this.handle, this.name);

  final String? handle;
  final String name;
}

class _InventorySettingsPanelState extends State<InventorySettingsPanel> {
  static const MethodChannel _channel =
      MethodChannel(SanctuaryBridge.channelName);

  PanelSettings _settings = const PanelSettings();
  PanelState _panelState = PanelState.loggedOut;
  String? _closeProblem;

  // Inventory browsing state. The stack's last level is the
  // folder on screen; Back pops one level. A fresh panel
  // open starts at the top level, so after Logout nothing
  // from the old session can linger here.
  final List<_FolderLevel> _stack = <_FolderLevel>[
    const _FolderLevel(null, 'My Inventory'),
  ];
  InventoryFolderView? _folderView;
  bool _fetching = false;
  String _search = '';
  int _fetchStamp = 0;

  @override
  void initState() {
    super.initState();
    final PanelState? injected = widget.initialState;
    if (injected != null) {
      _panelState = injected;
      if (_panelState.loggedIn) {
        _fetchFolder(retry: false);
      }
    } else {
      _loadPanelState();
    }
  }

  /// Asks the shell for names/counts state. Any failure —
  /// no channel, bad reply — leaves the honest logged-out
  /// state on screen instead of crashing the panel.
  Future<void> _loadPanelState() async {
    try {
      final Object? reply = await _channel.invokeMethod<Object?>(
        SanctuaryBridge.methodGetPanelState,
      );
      if (!mounted) {
        return;
      }
      setState(() {
        _panelState = PanelState.fromMap(reply);
      });
      if (_panelState.loggedIn) {
        await _fetchFolder(retry: false);
      }
    } on MissingPluginException {
      // No shell attached (tests, standalone run): stay
      // logged out, in plain words.
    } on PlatformException {
      // Shell could not answer: stay logged out.
    }
  }

  Future<InventoryFolderView> _loadFromShell(
    String? handle,
    bool retry,
  ) async {
    try {
      final Object? reply = await _channel.invokeMethod<Object?>(
        SanctuaryBridge.methodGetInventoryFolder,
        <String, Object?>{'folder': handle, 'retry': retry},
      );
      return InventoryFolderView.fromMap(reply);
    } on MissingPluginException {
      return InventoryFolderView.error(
        'Could not fetch your inventory from the grid. '
        'Check your connection and tap Retry.',
      );
    } on PlatformException {
      return InventoryFolderView.error(
        'Could not fetch your inventory from the grid. '
        'Check your connection and tap Retry.',
      );
    }
  }

  /// Fetches the folder on top of the stack. A stamp guards
  /// against a slow answer landing after the user has
  /// already navigated elsewhere.
  Future<void> _fetchFolder({required bool retry}) async {
    final int stamp = ++_fetchStamp;
    setState(() {
      _fetching = true;
    });
    final InventoryLoader loader =
        widget.inventoryLoader ?? _loadFromShell;
    InventoryFolderView view;
    try {
      view = await loader(_stack.last.handle, retry);
    } catch (_) {
      view = InventoryFolderView.error(
        'Could not fetch your inventory from the grid. '
        'Check your connection and tap Retry.',
      );
    }
    if (!mounted || stamp != _fetchStamp) {
      return;
    }
    setState(() {
      _fetching = false;
      _folderView = view;
    });
  }

  void _openFolder(InventoryFolderEntry folder) {
    setState(() {
      _stack.add(_FolderLevel(folder.handle, folder.name));
      _folderView = null;
      _search = '';
    });
    _fetchFolder(retry: false);
  }

  void _goBack() {
    if (_stack.length <= 1) {
      return;
    }
    setState(() {
      _stack.removeLast();
      _folderView = null;
      _search = '';
    });
    _fetchFolder(retry: false);
  }

  Future<void> _close() async {
    final VoidCallback? injected = widget.onClose;
    if (injected != null) {
      injected();
      return;
    }
    try {
      await _channel.invokeMethod<void>(SanctuaryBridge.methodClose);
    } on MissingPluginException {
      _showCloseProblem();
    } on PlatformException {
      _showCloseProblem();
    }
  }

  void _showCloseProblem() {
    if (!mounted) {
      return;
    }
    setState(() {
      _closeProblem =
          'Tap the phone Back button to return to Panels.';
    });
  }

  List<Widget> _inventoryWidgets(TextTheme textTheme) {
    final List<Widget> widgets = <Widget>[
      Text('Inventory', style: textTheme.titleMedium),
      const SizedBox(height: 8),
      const Text(inventoryReadOnlyWording),
      const SizedBox(height: 12),
    ];
    if (!_panelState.loggedIn) {
      widgets.add(
        const Text(
          'Log in first, then open this panel to see your '
          'inventory.',
        ),
      );
      return widgets;
    }
    if (_stack.length > 1) {
      final String parentName = _stack[_stack.length - 2].name;
      widgets.add(
        OutlinedButton(
          onPressed: _fetching ? null : _goBack,
          child: Text('Back to $parentName'),
        ),
      );
      widgets.add(const SizedBox(height: 12));
    }
    widgets.add(
      Text(
        _stack.last.name,
        style: textTheme.titleSmall,
      ),
    );
    widgets.add(const SizedBox(height: 8));

    final InventoryFolderView? view = _folderView;
    if (_fetching && view == null) {
      widgets.add(const Text(inventoryFetchingWording));
      return widgets;
    }
    if (view == null) {
      widgets.add(const Text(inventoryFetchingWording));
      return widgets;
    }
    if (view.isError) {
      widgets.add(Text(view.message));
      widgets.add(const SizedBox(height: 12));
      widgets.add(
        OutlinedButton(
          onPressed:
              _fetching ? null : () => _fetchFolder(retry: true),
          child: const Text('Retry'),
        ),
      );
      return widgets;
    }

    widgets.add(Text(view.countsLine));
    if (view.note.isNotEmpty) {
      widgets.add(const SizedBox(height: 4));
      widgets.add(Text(view.note));
      widgets.add(const SizedBox(height: 8));
      widgets.add(
        OutlinedButton(
          onPressed:
              _fetching ? null : () => _fetchFolder(retry: true),
          child: const Text('Retry'),
        ),
      );
    }
    final String? truncatedLine = view.truncatedLine;
    if (truncatedLine != null) {
      widgets.add(const SizedBox(height: 4));
      widgets.add(Text(truncatedLine));
    }
    widgets.add(const SizedBox(height: 12));
    widgets.add(
      TextField(
        decoration: const InputDecoration(
          labelText: 'Search this folder',
          border: OutlineInputBorder(),
        ),
        onChanged: (String value) {
          setState(() {
            _search = value.trim().toLowerCase();
          });
        },
      ),
    );
    widgets.add(const SizedBox(height: 8));

    final List<InventoryFolderEntry> folders = view.folders
        .where(
          (InventoryFolderEntry folder) =>
              _search.isEmpty ||
              folder.name.toLowerCase().contains(_search),
        )
        .toList();
    final List<InventoryItemEntry> items = view.items
        .where(
          (InventoryItemEntry item) =>
              _search.isEmpty ||
              item.name.toLowerCase().contains(_search),
        )
        .toList();

    if (view.isEmpty) {
      widgets.add(const Text(inventoryEmptyFolderWording));
    } else if (folders.isEmpty && items.isEmpty) {
      widgets.add(
        const Text('Nothing in this folder matches that search.'),
      );
    }
    for (final InventoryFolderEntry folder in folders) {
      widgets.add(
        ListTile(
          leading: const Icon(Icons.folder),
          title: Text(folder.name),
          subtitle: Text(folder.subtitle),
          trailing: const Icon(Icons.chevron_right),
          onTap: _fetching ? null : () => _openFolder(folder),
        ),
      );
    }
    for (final InventoryItemEntry item in items) {
      widgets.add(
        ListTile(
          leading: const Icon(Icons.insert_drive_file),
          title: Text(item.name),
          subtitle: Text(item.type),
        ),
      );
    }
    if (_fetching) {
      widgets.add(const SizedBox(height: 8));
      widgets.add(const Text(inventoryFetchingWording));
    }
    return widgets;
  }

  @override
  Widget build(BuildContext context) {
    final TextTheme textTheme = Theme.of(context).textTheme;
    return Scaffold(
      appBar: AppBar(
        title: Text('Wiccan Sanctuary ${_panelState.version}'),
        actions: <Widget>[
          TextButton(
            onPressed: _close,
            child: const Text('Close'),
          ),
        ],
      ),
      body: MediaQuery(
        data: MediaQuery.of(context).copyWith(
          textScaler: TextScaler.linear(_settings.textScale),
        ),
        child: ListView(
          padding: const EdgeInsets.all(20),
          children: <Widget>[
            Text(
              'Inventory & settings (Flutter)',
              style: textTheme.headlineSmall,
            ),
            const SizedBox(height: 8),
            Text(_panelState.summaryLine),
            if (_closeProblem != null) ...<Widget>[
              const SizedBox(height: 8),
              Text(_closeProblem!),
            ],
            const SizedBox(height: 16),
            OutlinedButton(
              onPressed: _close,
              child: const Text('Close'),
            ),
            const SizedBox(height: 24),
            ..._inventoryWidgets(textTheme),
            const SizedBox(height: 24),
            Text('Settings', style: textTheme.titleMedium),
            const SizedBox(height: 8),
            const Text(
              'These settings change this panel only. They do not '
              'change login, chat or friends.',
            ),
            SwitchListTile(
              title: const Text('Larger panel text'),
              value: _settings.largerText,
              onChanged: (bool value) {
                setState(() {
                  _settings = _settings.copyWith(largerText: value);
                });
              },
            ),
            SwitchListTile(
              title: const Text('Show help tips'),
              value: _settings.showHelpTips,
              onChanged: (bool value) {
                setState(() {
                  _settings = _settings.copyWith(showHelpTips: value);
                });
              },
            ),
            if (_settings.showHelpTips) ...<Widget>[
              const SizedBox(height: 8),
              const Text(
                'Tip: your profile and plain help are on the Panels '
                'tab under Profile & help (React).',
              ),
            ],
          ],
        ),
      ),
    );
  }
}
