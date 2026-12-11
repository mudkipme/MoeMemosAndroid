// Material widgets are shared with flutter_markdown_plus.
// ignore_for_file: deprecated_member_use
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:moe_memos/data/memo.dart';
import 'package:moe_memos/data/notebook.dart';
import 'package:moe_memos/main.dart';
import 'package:moe_memos/ui/markdown_view.dart';
import 'package:moe_memos/ui/style.dart';

class _LocalNotebook extends ChangeNotifier implements Notebook {
  @override
  List<Memo> memos = [];
  @override
  String get scope => Notebook.local;
  @override
  Account? get account => null;
  @override
  Object? get syncError => null;
  @override
  bool get syncing => false;

  @override
  Future<void> save(
    Memo? original,
    String content,
    String visibility,
    List<Attachment> retained,
    List<PickedAttachment> added,
  ) async {
    final now = DateTime.now();
    memos.add(Memo(id: 'new', content: content, created: now, updated: now));
    notifyListeners();
  }

  @override
  Future<void> change(
    String id, {
    bool? pinned,
    bool? archived,
    bool delete = false,
    String? content,
  }) async {
    memos = memos
        .map(
          (memo) => memo.id == id
              ? memo.copyWith(
                  pinned: pinned,
                  archived: archived,
                  deleted: delete,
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

void main() {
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
}
