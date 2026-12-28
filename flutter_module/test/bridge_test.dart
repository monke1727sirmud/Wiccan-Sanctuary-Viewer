import 'package:material_ui/material_ui.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:wiccan_sanctuary_panels/bridge.dart';
import 'package:wiccan_sanctuary_panels/main.dart';

void main() {
  test('ready message carries its type', () {
    final String message = SanctuaryBridge.buildPanelsReadyMessage();
    expect(SanctuaryBridge.readMessageType(message), 'panels.ready');
  });

  test('unknown shapes read as null', () {
    expect(SanctuaryBridge.readMessageType('{"other":1}'), isNull);
    expect(SanctuaryBridge.readMessageType('[1,2]'), isNull);
  });

  test('bad json reads as null instead of throwing', () {
    expect(SanctuaryBridge.readMessageType('not json'), isNull);
    expect(SanctuaryBridge.readMessageType(''), isNull);
    expect(SanctuaryBridge.readMessageType('{"type":7}'), isNull);
  });

  test('panel settings default to current behaviour', () {
    const PanelSettings settings = PanelSettings();
    expect(settings.largerText, isFalse);
    expect(settings.showHelpTips, isTrue);
    expect(settings.textScale, 1.0);
  });

  test('larger text setting scales panel text only', () {
    const PanelSettings settings = PanelSettings(largerText: true);
    expect(settings.textScale, 1.3);
    final PanelSettings changed = settings.copyWith(showHelpTips: false);
    expect(changed.largerText, isTrue);
    expect(changed.showHelpTips, isFalse);
  });

  test('inventory wording is honest about read-only', () {
    expect(inventoryReadOnlyWording, contains('Read-only for now'));
    expect(inventoryReadOnlyWording, contains('not wear, rez'));
    expect(inventoryFetchingWording, 'Fetching your inventory…');
    expect(inventoryEmptyFolderWording, 'This folder is empty.');
  });

  testWidgets('panel shows inventory honesty and settings toggles',
      (WidgetTester tester) async {
    await tester.pumpWidget(const SanctuaryPanelsApp());
    expect(find.text('Wiccan Sanctuary 0.5.1'), findsOneWidget);
    expect(find.text('Inventory & settings (Flutter)'), findsOneWidget);
    expect(find.text(inventoryReadOnlyWording), findsOneWidget);
    expect(find.text('Larger panel text'), findsOneWidget);
    expect(find.text('Show help tips'), findsOneWidget);
    expect(find.byType(Switch), findsNWidgets(2));
  });

  testWidgets('help tips toggle hides the tip', (WidgetTester tester) async {
    await tester.pumpWidget(const SanctuaryPanelsApp());
    expect(find.textContaining('Tip:'), findsOneWidget);
    await tester.tap(find.text('Show help tips'));
    await tester.pump();
    expect(find.textContaining('Tip:'), findsNothing);
  });

  test('panel state map carries names and counts only', () {
    final PanelState state = PanelState.fromMap(<String, Object?>{
      'version': '0.5.1',
      'gridName': 'Elysium Isles',
      'avatarName': 'Example Avatar',
      'friendsCount': 21,
      'onlineCount': 0,
    });
    expect(state.loggedIn, isTrue);
    expect(
      state.summaryLine,
      'Signed in as Example Avatar on Elysium Isles. '
      '21 friends, 0 online.',
    );
  });

  test('bad panel state reads as not logged in', () {
    expect(PanelState.fromMap(null).summaryLine, 'Not logged in.');
    expect(PanelState.fromMap('junk').summaryLine, 'Not logged in.');
    expect(
      PanelState.fromMap(<String, Object?>{
        'avatarName': '  ',
        'friendsCount': 21,
      }).summaryLine,
      'Not logged in.',
    );
    final PanelState clamped = PanelState.fromMap(<String, Object?>{
      'avatarName': 'Example Avatar',
      'friendsCount': -3,
      'onlineCount': 99,
    });
    expect(clamped.friendsCount, 0);
    expect(clamped.onlineCount, 0);
  });

  testWidgets('panel shows not logged in and a working Close',
      (WidgetTester tester) async {
    bool closed = false;
    await tester.pumpWidget(
      SanctuaryPanelsApp(onClose: () => closed = true),
    );
    await tester.pump();
    expect(find.text('Not logged in.'), findsOneWidget);
    expect(find.text('Close'), findsWidgets);
    await tester.tap(find.widgetWithText(OutlinedButton, 'Close'));
    await tester.pump();
    expect(closed, isTrue);
  });

  testWidgets('panel shows signed-in names and counts',
      (WidgetTester tester) async {
    await tester.pumpWidget(
      const SanctuaryPanelsApp(
        initialState: PanelState(
          version: '0.5.1',
          gridName: 'Elysium Isles',
          avatarName: 'Example Avatar',
          friendsCount: 21,
          onlineCount: 0,
        ),
      ),
    );
    expect(
      find.text(
        'Signed in as Example Avatar on Elysium Isles. '
        '21 friends, 0 online.',
      ),
      findsOneWidget,
    );
    expect(find.text(inventoryReadOnlyWording), findsOneWidget);
  });

  PanelState signedIn() {
    return const PanelState(
      version: '0.5.1',
      gridName: 'Elysium Isles',
      avatarName: 'Example Avatar',
      friendsCount: 21,
      onlineCount: 0,
    );
  }

  InventoryFolderView topLevel() {
    return InventoryFolderView.fromMap(<String, Object?>{
      'status': 'ok',
      'folderName': 'My Inventory',
      'folders': <Object?>[
        <String, Object?>{
          'handle': 'folder-1',
          'name': 'Objects',
          'subfolderCount': 2,
        },
        <String, Object?>{
          'handle': 'folder-2',
          'name': 'Clothing',
          'subfolderCount': 0,
        },
      ],
      'items': <Object?>[
        <String, Object?>{'name': 'Welcome Note', 'type': 'notecard'},
      ],
      'folderCount': 2,
      'itemCount': 1,
      'shownCount': 3,
      'totalCount': 3,
      'truncated': false,
      'message': '',
    });
  }

  test('folder view parses names, types and counts only', () {
    final InventoryFolderView view = topLevel();
    expect(view.isError, isFalse);
    expect(view.countsLine, '2 folders, 1 item');
    expect(view.folders.first.subtitle, 'Folder · 2 folders inside');
    expect(view.items.single.type, 'notecard');
    expect(view.truncatedLine, isNull);
  });

  test('degraded folder view labels unknown items honestly', () {
    final InventoryFolderView view =
        InventoryFolderView.fromMap(<String, Object?>{
      'status': 'ok',
      'folderName': 'My Inventory',
      'folders': <Object?>[
        <String, Object?>{
          'handle': 'folder-1',
          'name': 'Objects',
          'subfolderCount': 0,
        },
      ],
      'items': <Object?>[],
      'folderCount': 1,
      'itemCount': 0,
      'shownCount': 1,
      'totalCount': 1,
      'truncated': false,
      'itemsKnown': false,
      'note': 'Folder names only \u2014 items could not be '
          'fetched. The grid did not answer.',
      'message': '',
    });
    expect(view.isError, isFalse);
    expect(view.itemsKnown, isFalse);
    // Unknown items never read as a real zero.
    expect(view.countsLine, '1 folder');
    expect(view.note, contains('Folder names only'));
  });

  test('bad folder views read as plain errors', () {
    expect(InventoryFolderView.fromMap(null).isError, isTrue);
    expect(InventoryFolderView.fromMap('junk').isError, isTrue);
    final InventoryFolderView error =
        InventoryFolderView.fromMap(<String, Object?>{
      'status': 'error',
      'message': 'Could not fetch. Tap Retry.',
    });
    expect(error.isError, isTrue);
    expect(error.message, 'Could not fetch. Tap Retry.');
  });

  test('uuid-shaped names never reach the panel', () {
    final InventoryFolderView view =
        InventoryFolderView.fromMap(<String, Object?>{
      'status': 'ok',
      'folderName': '11111111-2222-3333-4444-555555555555',
      'folders': <Object?>[
        <String, Object?>{
          'handle': 'folder-1',
          'name': 'aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee',
          'subfolderCount': 0,
        },
      ],
      'items': <Object?>[
        <String, Object?>{
          'name': '12345678-1234-1234-1234-123456789abc',
          'type': 'object',
        },
      ],
      'folderCount': 1,
      'itemCount': 1,
      'shownCount': 2,
      'totalCount': 2,
      'truncated': false,
      'message': '',
    });
    expect(view.folderName, 'My Inventory');
    expect(view.folders.single.name, 'Unnamed folder');
    expect(view.items.single.name, 'Unnamed item');
  });

  testWidgets('inventory loads, opens a folder and goes back',
      (WidgetTester tester) async {
    final List<String?> asked = <String?>[];
    Future<InventoryFolderView> loader(String? handle, bool retry) async {
      asked.add(handle);
      if (handle == null) {
        return topLevel();
      }
      return InventoryFolderView.fromMap(<String, Object?>{
        'status': 'ok',
        'folderName': 'Objects',
        'folders': <Object?>[],
        'items': <Object?>[
          <String, Object?>{'name': 'Wooden Chair', 'type': 'object'},
        ],
        'folderCount': 0,
        'itemCount': 1,
        'shownCount': 1,
        'totalCount': 1,
        'truncated': false,
        'message': '',
      });
    }

    await tester.pumpWidget(
      SanctuaryPanelsApp(
        initialState: signedIn(),
        inventoryLoader: loader,
      ),
    );
    await tester.pump();
    await tester.pump();
    expect(find.text('My Inventory'), findsOneWidget);
    expect(find.text('2 folders, 1 item'), findsOneWidget);
    expect(find.text('Objects'), findsOneWidget);
    await tester.drag(find.byType(ListView), const Offset(0, -300));
    await tester.pump();
    expect(find.text('Welcome Note'), findsOneWidget);
    expect(find.text('notecard'), findsOneWidget);
    await tester.drag(find.byType(ListView), const Offset(0, 300));
    await tester.pump();

    await tester.tap(find.text('Objects'));
    await tester.pump();
    await tester.pump();
    expect(asked, <String?>[null, 'folder-1']);
    expect(find.text('Wooden Chair'), findsOneWidget);
    expect(find.text('object'), findsOneWidget);
    expect(find.text('Back to My Inventory'), findsOneWidget);

    await tester.tap(find.text('Back to My Inventory'));
    await tester.pump();
    await tester.pump();
    await tester.drag(find.byType(ListView), const Offset(0, -300));
    await tester.pump();
    expect(find.text('Objects'), findsOneWidget);
    expect(find.text('Back to My Inventory'), findsNothing);
  });

  testWidgets('inventory shows loading, then empty folder',
      (WidgetTester tester) async {
    Future<InventoryFolderView> loader(String? handle, bool retry) {
      return Future<InventoryFolderView>.delayed(
        const Duration(milliseconds: 50),
        () => InventoryFolderView.fromMap(<String, Object?>{
          'status': 'ok',
          'folderName': 'My Inventory',
          'folders': <Object?>[],
          'items': <Object?>[],
          'folderCount': 0,
          'itemCount': 0,
          'shownCount': 0,
          'totalCount': 0,
          'truncated': false,
          'message': '',
        }),
      );
    }

    await tester.pumpWidget(
      SanctuaryPanelsApp(
        initialState: signedIn(),
        inventoryLoader: loader,
      ),
    );
    await tester.pump();
    expect(find.text(inventoryFetchingWording), findsOneWidget);
    await tester.pump(const Duration(milliseconds: 60));
    await tester.pump();
    expect(find.text(inventoryEmptyFolderWording), findsOneWidget);
    expect(find.text('0 folders, 0 items'), findsOneWidget);
  });

  testWidgets('inventory error offers Retry and recovers',
      (WidgetTester tester) async {
    int calls = 0;
    Future<InventoryFolderView> loader(String? handle, bool retry) async {
      calls++;
      if (calls == 1) {
        return InventoryFolderView.error(
          'Could not fetch your inventory from the grid. '
          'Check your connection and tap Retry.',
        );
      }
      expect(retry, isTrue);
      return topLevel();
    }

    await tester.pumpWidget(
      SanctuaryPanelsApp(
        initialState: signedIn(),
        inventoryLoader: loader,
      ),
    );
    await tester.pump();
    await tester.pump();
    expect(find.textContaining('Could not fetch'), findsOneWidget);
    await tester.tap(find.text('Retry'));
    await tester.pump();
    await tester.pump();
    expect(find.text('Objects'), findsOneWidget);
  });

  testWidgets('search filters this folder by name',
      (WidgetTester tester) async {
    await tester.pumpWidget(
      SanctuaryPanelsApp(
        initialState: signedIn(),
        inventoryLoader: (String? handle, bool retry) async => topLevel(),
      ),
    );
    await tester.pump();
    await tester.pump();
    await tester.enterText(
      find.widgetWithText(TextField, 'Search this folder'),
      'cloth',
    );
    await tester.pump();
    expect(find.text('Clothing'), findsOneWidget);
    expect(find.text('Objects'), findsNothing);
    expect(find.text('Welcome Note'), findsNothing);
  });

  testWidgets('not logged in shows no inventory fetch',
      (WidgetTester tester) async {
    bool called = false;
    await tester.pumpWidget(
      SanctuaryPanelsApp(
        inventoryLoader: (String? handle, bool retry) async {
          called = true;
          return topLevel();
        },
      ),
    );
    await tester.pump();
    expect(find.text('Not logged in.'), findsOneWidget);
    expect(
      find.text(
        'Log in first, then open this panel to see your '
        'inventory.',
      ),
      findsOneWidget,
    );
    expect(called, isFalse);
  });
}
