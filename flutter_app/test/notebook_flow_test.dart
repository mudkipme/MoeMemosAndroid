// Material widgets are shared with flutter_markdown_plus.
// ignore_for_file: deprecated_member_use
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:moe_memos/data/memo.dart';
import 'package:moe_memos/data/memos_api.dart';
import 'package:moe_memos/data/notebook.dart';
import 'package:moe_memos/main.dart';
import 'package:moe_memos/ui/markdown_view.dart';
import 'package:moe_memos/ui/settings.dart';
import 'package:moe_memos/ui/style.dart';

class _LocalNotebook extends ChangeNotifier implements Notebook {
  @override
  List<Memo> memos = [];
  @override
  List<Account> get accounts => [];
  @override
  List<NotebookTab> navigationTabs = NotebookTab.values;
  @override
  Future<void> setNavigationTabs(Iterable<NotebookTab> tabs) async {
    navigationTabs = NotebookTab.values.where(tabs.contains).toList();
    notifyListeners();
  }

  @override
  String get scope => Notebook.local;
  @override
  Account? get account => null;
  @override
  Object? get syncError => null;
  @override
  bool get syncing => false;
  @override
  String get defaultVisibility => 'PRIVATE';
  @override
  NotebookPreferences preferences = const NotebookPreferences();
  @override
  Future<void> sync() async {}

  @override
  Future<Memo> save(
    Memo? original,
    String content,
    String visibility,
    List<Attachment> retained,
    List<PickedAttachment> added, {
    bool syncNow = true,
  }) async {
    final now = DateTime.now();
    final memo =
        original?.copyWith(content: content) ??
        Memo(id: 'new', content: content, created: now, updated: now);
    memos.removeWhere((item) => item.id == memo.id);
    memos.add(memo);
    notifyListeners();
    return memo;
  }

  @override
  Future<void> change(
    String id, {
    bool? pinned,
    bool? archived,
    bool delete = false,
    bool? deleteFromServer,
    String? content,
  }) async {
    memos = memos
        .map(
          (memo) => memo.id == id
              ? delete
                    ? memo.markDeleted(
                        onServer: deleteFromServer ?? preferences.syncDeletions,
                        at: DateTime.now(),
                      )
                    : memo.copyWith(
                        pinned: pinned,
                        archived: archived,
                        content: content,
                      )
              : memo,
        )
        .toList();
    notifyListeners();
  }

  @override
  dynamic noSuchMethod(Invocation invocation) => super.noSuchMethod(invocation);
}

class _ServerNotebook extends _LocalNotebook {
  @override
  Account? get account => const Account(
    'server',
    'https://notes.example.net/',
    'users/1',
    'Memos',
    ApiVersion.calendar,
  );
  @override
  String get scope => account!.id;
  @override
  List<Account> get accounts => [account!];
  @override
  ServerInfo? get serverInfo => null;
  @override
  String? get certificateName => null;
  @override
  DateTime? get lastSync => null;
  @override
  int get pending => memos.where((memo) => memo.pending).length;

  @override
  Future<void> setPreferences({
    bool? autosave,
    bool? searchArchived,
    bool? syncDeletions,
    String? visibility,
  }) async {
    preferences = NotebookPreferences(
      autosave: autosave ?? preferences.autosave,
      searchArchived: searchArchived ?? preferences.searchArchived,
      syncDeletions: syncDeletions ?? preferences.syncDeletions,
      visibility: visibility == 'SERVER'
          ? null
          : visibility ?? preferences.visibility,
    );
    notifyListeners();
  }

  @override
  Future<MemoPage> explore([String? cursor]) async {
    final now = DateTime.now();
    final text = cursor == null ? 'Shared memo one' : 'Shared memo two';
    return (
      memos: [Memo(id: text, content: text, created: now, updated: now)],
      next: cursor == null ? 'page-two' : null,
    );
  }
}

void main() {
  testWidgets(
    'bottom menu can hide the current page and leave one page visible',
    (tester) async {
      final book = _LocalNotebook();
      await tester.pumpWidget(MaterialApp(home: NotebookHome(book: book)));
      await tester.tap(find.widgetWithText(NavigationDestination, 'Archive'));
      await tester.pumpAndSettle();

      Future<void> openMenu() async {
        await tester.tap(find.byTooltip('Settings'));
        await tester.pumpAndSettle();
        await tester.scrollUntilVisible(find.text('Bottom menu'), 150);
        await tester.tap(find.text('Bottom menu'));
        await tester.pumpAndSettle();
      }

      Future<void> saveMenu() async {
        await tester.tap(find.widgetWithText(FilledButton, 'Save'));
        await tester.pumpAndSettle();
        await tester.pageBack();
        await tester.pumpAndSettle();
      }

      Finder option(String label) =>
          find.widgetWithText(CheckboxListTile, label);
      await openMenu();
      await tester.tap(option('Archive'));
      await tester.pumpAndSettle();
      await tester.tap(option('Timeline'));
      await tester.pumpAndSettle();
      await saveMenu();
      final bar = tester.widget<NavigationBar>(find.byType(NavigationBar));
      expect(
        bar.destinations.cast<NavigationDestination>().map(
          (item) => item.label,
        ),
        ['Tags', 'Explore'],
      );
      expect(bar.selectedIndex, 0);
      expect(find.byTooltip('New memo'), findsOneWidget);

      await openMenu();
      expect(tester.widget<CheckboxListTile>(option('Archive')).value, isFalse);
      await tester.tap(option('Explore'));
      await tester.pumpAndSettle();
      expect(tester.widget<CheckboxListTile>(option('Tags')).onChanged, isNull);
      await saveMenu();
      expect(book.navigationTabs, [NotebookTab.tags]);
      expect(find.byType(NavigationBar), findsNothing);
      await tester.tap(find.byTooltip('New memo'));
      await tester.pumpAndSettle();
      expect(find.byType(TextField), findsOneWidget);
    },
  );

  testWidgets('memo tags remain usable when the Tags page is hidden', (
    tester,
  ) async {
    final now = DateTime.now();
    final book = _LocalNotebook()
      ..navigationTabs = [NotebookTab.timeline, NotebookTab.archive]
      ..memos = [
        Memo(
          id: 'one',
          content: 'A named note #work',
          created: now,
          updated: now,
        ),
        Memo(id: 'two', content: 'Another note', created: now, updated: now),
      ];
    await tester.pumpWidget(MaterialApp(home: NotebookHome(book: book)));
    await tester.tap(find.text('#work'));
    await tester.pumpAndSettle();
    expect(find.widgetWithText(InputChip, '#work'), findsOneWidget);
    expect(find.text('Another note', findRichText: true), findsNothing);
    expect(
      tester.widget<NavigationBar>(find.byType(NavigationBar)).selectedIndex,
      0,
    );
  });

  test(
    'device-only and server deletion records survive storage with distinct sync behavior',
    () {
      final now = DateTime.utc(2026);
      final memo = Memo(
        id: 'local-id',
        remoteId: 'memos/one',
        content: 'Private note',
        created: now,
        updated: now,
      );
      final local = Memo.fromJson(
        memo.markDeleted(onServer: false, at: now).toJson(),
      );
      final server = Memo.fromJson(
        memo.markDeleted(onServer: true, at: now).toJson(),
      );
      expect(local.deleted, isTrue);
      expect(local.content, isEmpty);
      expect(local.remoteId, 'memos/one');
      expect(local.pending, isFalse);
      expect(local.keepOnPull, isTrue);
      expect(server.deleted && server.pending && server.keepOnPull, isTrue);
    },
  );

  testWidgets('disabling server deletion changes the delete confirmation', (
    tester,
  ) async {
    final book = _ServerNotebook();
    final now = DateTime.now();
    book.memos.add(
      Memo(
        id: 'one',
        remoteId: 'memos/one',
        content: 'Private note',
        created: now,
        updated: now,
      ),
    );
    await tester.pumpWidget(MaterialApp(home: NotebookSettings(book: book)));
    final flag = find.widgetWithText(SwitchListTile, 'Delete on server too');
    await tester.scrollUntilVisible(flag, 150);
    await tester.pumpAndSettle();
    await tester.tap(flag);
    await tester.pumpAndSettle();
    expect(book.preferences.syncDeletions, isFalse);

    await tester.pumpWidget(MaterialApp(home: NotebookHome(book: book)));
    await tester.pumpAndSettle();
    await tester.tap(find.byTooltip('Memo actions'));
    await tester.pumpAndSettle();
    await tester.tap(find.text('Delete'));
    await tester.pumpAndSettle();
    expect(
      find.text(
        'This removes the memo from this device and keeps the server copy.',
      ),
      findsOneWidget,
    );
    await tester.tap(find.text('Delete'));
    await tester.pumpAndSettle();
    expect(book.memos.single.deleted, isTrue);
    expect(book.memos.single.pending, isFalse);
  });
  test('checkbox editing skips task-like lines inside code fences', () {
    const content = '~~~md\n- [ ] Example\n~~~\n- [ ] Real task';
    expect(
      toggleTask(content, 0),
      '~~~md\n- [ ] Example\n~~~\n- [x] Real task',
    );
  });
  testWidgets('write, find by tag, check a task, archive, and restore a memo', (
    tester,
  ) async {
    tester.view.physicalSize = const Size(390, 844);
    tester.view.devicePixelRatio = 1;
    addTearDown(tester.view.resetPhysicalSize);
    addTearDown(tester.view.resetDevicePixelRatio);
    final book = _LocalNotebook();
    await tester.pumpWidget(
      MaterialApp(
        theme: notebookTheme(Brightness.light),
        home: NotebookHome(book: book),
      ),
    );
    await tester.pumpAndSettle();
    expect(find.text('Your notebook is empty'), findsOneWidget);
    await tester.tap(find.text('New memo'));
    await tester.pumpAndSettle();
    await tester.enterText(
      find.byType(TextField),
      '## Weekend\n\n- [ ] Water plants\n\n#garden',
    );
    await tester.pump();
    await tester.tap(find.text('Save'));
    await tester.pumpAndSettle();
    expect(book.memos.single.tags, {'garden'});
    await tester.tap(find.byIcon(Icons.check_box_outline_blank_rounded));
    await tester.pumpAndSettle();
    expect(book.memos.single.content, contains('[x]'));
    await tester.tap(find.text('#garden').last);
    await tester.pumpAndSettle();
    expect(find.text('Tags'), findsWidgets);
    await tester.tap(find.byTooltip('Memo actions'));
    await tester.pumpAndSettle();
    await tester.tap(find.text('Archive').last);
    await tester.pumpAndSettle();
    expect(book.memos.single.archived, isTrue);
    await tester.tap(find.byType(NavigationDestination).at(2));
    await tester.pumpAndSettle();
    await tester.tap(find.byTooltip('Memo actions'));
    await tester.pumpAndSettle();
    await tester.tap(find.text('Move to timeline'));
    await tester.pumpAndSettle();
    expect(book.memos.single.archived, isFalse);
    expect(tester.takeException(), isNull);
  });

  testWidgets(
    'Explore remains visible offline and fetches later pages for a server',
    (tester) async {
      await tester.pumpWidget(
        MaterialApp(home: NotebookHome(book: _LocalNotebook())),
      );
      await tester.tap(find.text('Explore'));
      await tester.pumpAndSettle();
      expect(find.text('Open settings'), findsOneWidget);

      await tester.pumpWidget(const SizedBox.shrink());
      await tester.pumpWidget(
        MaterialApp(home: NotebookHome(book: _ServerNotebook())),
      );
      await tester.tap(find.text('Explore'));
      await tester.pumpAndSettle();
      expect(find.text('Shared memo one', findRichText: true), findsOneWidget);
      await tester.tap(find.text('Load more'));
      await tester.pumpAndSettle();
      expect(find.text('Shared memo two', findRichText: true), findsOneWidget);
      expect(find.text('Load more'), findsNothing);
    },
  );

  testWidgets('autosave updates the same memo and flushes on close', (
    tester,
  ) async {
    final book = _LocalNotebook()
      ..preferences = const NotebookPreferences(autosave: true);
    await tester.pumpWidget(MaterialApp(home: NotebookHome(book: book)));
    await tester.tap(find.text('New memo'));
    await tester.pumpAndSettle();
    await tester.enterText(find.byType(TextField), 'Saved automatically');
    await tester.pump(const Duration(milliseconds: 700));
    await tester.pumpAndSettle();
    expect(book.memos.single.content, 'Saved automatically');
    await tester.enterText(find.byType(TextField), 'Latest edit');
    await tester.pump();
    await tester.tap(find.byTooltip('Close'));
    await tester.pumpAndSettle();
    expect(book.memos.single.content, 'Latest edit');
    expect(find.text('Discard changes?'), findsNothing);
    expect(find.text('Timeline'), findsWidgets);
  });
}
