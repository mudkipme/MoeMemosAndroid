import 'dart:async';

import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_localizations/flutter_localizations.dart';
import 'package:intl/intl.dart';

import 'data/memo.dart';
import 'data/memos_api.dart';
import 'data/notebook.dart';
import 'ui/editor.dart';
import 'ui/memo_card.dart';
import 'ui/settings.dart';
import 'ui/style.dart';

void main() {
  WidgetsFlutterBinding.ensureInitialized();
  runApp(const MoeMemos());
}

class MoeMemos extends StatefulWidget {
  const MoeMemos({super.key});
  @override
  State<MoeMemos> createState() => _MoeMemosState();
}

class _MoeMemosState extends State<MoeMemos> {
  late Future<Notebook> _notebook = Notebook.open();

  @override
  Widget build(BuildContext context) => MaterialApp(
    title: 'Moe Memos',
    debugShowCheckedModeBanner: false,
    theme: notebookTheme(Brightness.light),
    darkTheme: notebookTheme(Brightness.dark),
    supportedLocales: const [Locale('en'), Locale('zh')],
    localizationsDelegates: GlobalMaterialLocalizations.delegates,
    home: FutureBuilder<Notebook>(
      future: _notebook,
      builder: (context, snapshot) {
        if (snapshot.hasData) return NotebookHome(book: snapshot.requireData);
        return Scaffold(
          body: Center(
            child: snapshot.hasError
                ? Column(
                    mainAxisSize: MainAxisSize.min,
                    spacing: 16,
                    children: [
                      Text(tr(context, '无法打开笔记本', 'Could not open notebook')),
                      FilledButton(
                        onPressed: () =>
                            setState(() => _notebook = Notebook.open()),
                        child: Text(tr(context, '重试', 'Try again')),
                      ),
                    ],
                  )
                : const CircularProgressIndicator(),
          ),
        );
      },
    ),
  );
}

enum _Tab { timeline, tags, archive, explore }

class NotebookHome extends StatefulWidget {
  const NotebookHome({super.key, required this.book});
  final Notebook book;
  @override
  State<NotebookHome> createState() => _NotebookHomeState();
}

class _NotebookHomeState extends State<NotebookHome>
    with WidgetsBindingObserver {
  static const _shareChannel = MethodChannel('moe_memos/share');
  Notebook get book => widget.book;
  final _search = TextEditingController();
  _Tab _tab = _Tab.timeline;
  String? _tag;
  String? _lastScope;
  DateTime? _day;
  bool _searching = false;
  bool _receiving = false;
  Future<List<Memo>>? _explore;

  @override
  void initState() {
    super.initState();
    _lastScope = book.scope;
    book.addListener(_scopeChanged);
    WidgetsBinding.instance.addObserver(this);
    _shareChannel.setMethodCallHandler((_) async {
      await _receiveShare();
    });
    WidgetsBinding.instance.addPostFrameCallback((_) => _receiveShare());
  }

  void _scopeChanged() {
    if (_lastScope == book.scope) return;
    _lastScope = book.scope;
    setState(() {
      _tab = _Tab.timeline;
      _tag = null;
      _day = null;
      _explore = null;
    });
  }

  Future<void> _receiveShare() async {
    if (!mounted || _receiving || ModalRoute.of(context)?.isCurrent != true) {
      return;
    }
    _receiving = true;
    try {
      final data = await _shareChannel.invokeMapMethod<String, dynamic>('take');
      if (!mounted || data == null) return;
      final files = (data['files'] as List? ?? [])
          .cast<Map>()
          .map(
            (item) => PickedAttachment(
              item['name'] as String,
              item['path'] as String,
            ),
          )
          .toList();
      final text = data['text'] as String?;
      if ((text == null || text.isEmpty) && files.isEmpty) {
        notice(
          context,
          tr(
            context,
            '无法导入分享内容。单个附件最大 24 MB。',
            'Could not import shared content. Each file must be 24 MB or smaller.',
          ),
        );
        return;
      }
      await Navigator.of(context).push<void>(
        MaterialPageRoute(
          builder: (_) =>
              MemoEditor(book: book, sharedText: text, sharedFiles: files),
        ),
      );
      await _shareChannel.invokeMethod<void>(
        'release',
        files.map((file) => file.path).toList(),
      );
      _receiving = false;
      if (mounted) unawaited(_receiveShare());
    } on MissingPluginException {
      // Share intake is provided by the Android host.
    } finally {
      _receiving = false;
    }
  }

  @override
  void didChangeAppLifecycleState(AppLifecycleState state) {
    if (state == AppLifecycleState.resumed) {
      unawaited(book.sync());
      unawaited(_receiveShare());
    }
  }

  @override
  void dispose() {
    WidgetsBinding.instance.removeObserver(this);
    _shareChannel.setMethodCallHandler(null);
    book.removeListener(_scopeChanged);
    _search.dispose();
    super.dispose();
  }

  void _select(_Tab tab, {String? tag}) {
    _search.clear();
    setState(() {
      _tab = tab;
      _tag = tag;
      _day = null;
      _searching = false;
      if (tab == _Tab.explore) _explore = book.explore();
    });
  }

  Widget _destination(
    _Tab tab,
    IconData icon,
    IconData active,
    String zh,
    String en,
  ) => NavigationDestination(
    icon: Icon(icon),
    selectedIcon: Icon(active),
    label: tr(context, zh, en),
  );

  @override
  Widget build(BuildContext context) => ListenableBuilder(
    listenable: book,
    builder: (context, _) {
      final colors = Theme.of(context).colorScheme;
      final tabs = [
        _Tab.timeline,
        _Tab.tags,
        _Tab.archive,
        if (book.account != null) _Tab.explore,
      ];
      final active = book.memos
          .where((memo) => !memo.deleted && !memo.archived)
          .toList();
      final notebookName =
          book.account?.label ?? tr(context, '本地笔记本', 'On this device');
      final search = _search.text.trim().toLowerCase();
      final heading = switch (_tab) {
        _Tab.timeline => tr(context, '时间线', 'Timeline'),
        _Tab.tags => tr(context, '标签', 'Tags'),
        _Tab.archive => tr(context, '归档', 'Archive'),
        _Tab.explore => tr(context, '发现', 'Explore'),
      };
      return Scaffold(
        appBar: AppBar(
          titleSpacing: 20,
          title: _searching
              ? TextField(
                  controller: _search,
                  autofocus: true,
                  onChanged: (_) => setState(() {}),
                  decoration: InputDecoration(
                    prefixIcon: const Icon(Icons.search_rounded),
                    hintText: tr(context, '搜索笔记…', 'Search memos…'),
                    isDense: true,
                  ),
                )
              : Row(
                  spacing: 10,
                  children: [
                    DecoratedBox(
                      decoration: BoxDecoration(
                        color: colors.primaryContainer,
                        borderRadius: BorderRadius.circular(13),
                      ),
                      child: Padding(
                        padding: const EdgeInsets.all(8),
                        child: Icon(
                          Icons.sticky_note_2_outlined,
                          size: 21,
                          color: colors.onPrimaryContainer,
                        ),
                      ),
                    ),
                    const Flexible(
                      child: Text(
                        'Moe Memos',
                        style: TextStyle(
                          fontWeight: FontWeight.w700,
                          letterSpacing: -.65,
                        ),
                      ),
                    ),
                  ],
                ),
          actions: [
            if (_tab != _Tab.explore)
              IconButton(
                tooltip: _searching
                    ? tr(context, '关闭搜索', 'Close search')
                    : tr(context, '搜索', 'Search'),
                onPressed: () => setState(() {
                  _searching = !_searching;
                  if (!_searching) _search.clear();
                }),
                icon: Icon(
                  _searching ? Icons.close_rounded : Icons.search_rounded,
                ),
              ),
            IconButton(
              tooltip: tr(context, '设置', 'Settings'),
              onPressed: () => Navigator.of(context).push<void>(
                MaterialPageRoute(builder: (_) => NotebookSettings(book: book)),
              ),
              icon: const Icon(Icons.tune_rounded),
            ),
            const SizedBox(width: 8),
          ],
        ),
        bottomNavigationBar: NavigationBar(
          selectedIndex: tabs.indexOf(_tab),
          onDestinationSelected: (index) => _select(tabs[index]),
          destinations: [
            _destination(
              _Tab.timeline,
              Icons.view_agenda_outlined,
              Icons.view_agenda_rounded,
              '时间线',
              'Timeline',
            ),
            _destination(
              _Tab.tags,
              Icons.tag_outlined,
              Icons.tag_rounded,
              '标签',
              'Tags',
            ),
            _destination(
              _Tab.archive,
              Icons.archive_outlined,
              Icons.archive_rounded,
              '归档',
              'Archive',
            ),
            if (book.account != null)
              _destination(
                _Tab.explore,
                Icons.explore_outlined,
                Icons.explore_rounded,
                '发现',
                'Explore',
              ),
          ],
        ),
        floatingActionButton: _tab == _Tab.timeline
            ? FloatingActionButton.extended(
                onPressed: () => editMemo(context, book),
                icon: const Icon(Icons.add_rounded),
                label: Text(tr(context, '新笔记', 'New memo')),
              )
            : null,
        body: SafeArea(
          top: false,
          bottom: false,
          child: Center(
            child: ConstrainedBox(
              constraints: const BoxConstraints(maxWidth: 792),
              child: Column(
                children: [
                  if (book.syncing) const LinearProgressIndicator(minHeight: 2),
                  if (book.syncError != null && !book.syncing)
                    Padding(
                      padding: const EdgeInsets.fromLTRB(20, 6, 20, 0),
                      child: Material(
                        color: colors.errorContainer,
                        borderRadius: BorderRadius.circular(16),
                        child: ListTile(
                          dense: true,
                          leading: Icon(
                            Icons.cloud_off_outlined,
                            color: colors.onErrorContainer,
                          ),
                          title: Text(switch (book.syncError) {
                            MemosException(status: 401 || 403) => tr(
                              context,
                              '同步暂停，请重新连接账号',
                              'Sync paused. Reconnect your account.',
                            ),
                            _ => tr(
                              context,
                              '同步暂不可用，修改已保存到设备',
                              'Sync unavailable. Your changes are saved.',
                            ),
                          }, style: TextStyle(color: colors.onErrorContainer)),
                          trailing: TextButton(
                            onPressed: book.sync,
                            child: Text(tr(context, '重试', 'Retry')),
                          ),
                        ),
                      ),
                    ),
                  Expanded(
                    child: _tab == _Tab.explore
                        ? _publicFeed(heading)
                        : _personalFeed(heading, notebookName, active, search),
                  ),
                ],
              ),
            ),
          ),
        ),
      );
    },
  );

  Widget _personalFeed(
    String heading,
    String notebookName,
    List<Memo> active,
    String search,
  ) {
    final timeline = _tab == _Tab.timeline;
    final archived = _tab == _Tab.archive;
    final notes =
        (archived
                ? book.memos.where((memo) => memo.archived && !memo.deleted)
                : active)
            .where(
              (memo) =>
                  (_tag == null || memo.tags.contains(_tag)) &&
                  (_day == null ||
                      DateUtils.isSameDay(memo.created.toLocal(), _day)) &&
                  (search.isEmpty ||
                      memo.content.toLowerCase().contains(search) ||
                      memo.tags.any(
                        (tag) => '#${tag.toLowerCase()}'.contains(search),
                      ) ||
                      memo.attachments.any(
                        (file) => file.name.toLowerCase().contains(search),
                      )),
            )
            .toList()
          ..sort(
            (a, b) => a.pinned != b.pinned
                ? (a.pinned ? -1 : 1)
                : b.created.compareTo(a.created),
          );
    final groups = <String, int>{};
    for (final memo in active) {
      for (final tag in memo.tags) {
        groups.update(tag, (count) => count + 1, ifAbsent: () => 1);
      }
    }
    final showTags = _tab == _Tab.tags && _tag == null && search.isEmpty;
    final theme = Theme.of(context);
    final locale = Localizations.localeOf(context).toLanguageTag();
    final tags = groups.keys.toList()
      ..sort((a, b) => groups[b]!.compareTo(groups[a]!));
    final message = search.isNotEmpty
        ? tr(context, '没有匹配的笔记', 'No matching memos')
        : archived
        ? tr(context, '归档为空', 'No archived memos')
        : _day != null
        ? tr(context, '这一天没有笔记', 'No memos on this day')
        : showTags
        ? tr(context, '笔记中还没有标签', 'No tags yet')
        : tr(context, '还没有笔记', 'Your notebook is empty');
    final content = CustomScrollView(
      key: PageStorageKey('${_tab.name}-${book.scope}'),
      physics: const AlwaysScrollableScrollPhysics(),
      slivers: [
        SliverPadding(
          padding: const EdgeInsets.fromLTRB(20, 10, 20, 0),
          sliver: SliverToBoxAdapter(
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                if (timeline && !_searching) ...[
                  _ActivityPanel(
                    name: notebookName,
                    memos: active,
                    selected: _day,
                    onDay: (day) => setState(
                      () => _day = DateUtils.isSameDay(_day, day) ? null : day,
                    ),
                  ),
                  const SizedBox(height: 23),
                ],
                Row(
                  children: [
                    Expanded(
                      child: Text(
                        heading,
                        style: theme.textTheme.headlineSmall?.copyWith(
                          fontWeight: FontWeight.w700,
                          letterSpacing: -.6,
                        ),
                      ),
                    ),
                    if (book.account != null && !book.syncing)
                      IconButton(
                        tooltip: tr(context, '立即同步', 'Sync now'),
                        onPressed: book.sync,
                        icon: const Icon(Icons.sync_rounded),
                      ),
                  ],
                ),
                if (_tag != null || _day != null)
                  Padding(
                    padding: const EdgeInsets.only(top: 4),
                    child: InputChip(
                      label: Text(
                        _tag == null
                            ? DateFormat.MMMd(locale).format(_day!)
                            : '#$_tag',
                      ),
                      onDeleted: () => setState(() {
                        _tag = null;
                        _day = null;
                      }),
                    ),
                  ),
                const SizedBox(height: 12),
              ],
            ),
          ),
        ),
        if (showTags && tags.isNotEmpty)
          SliverPadding(
            padding: const EdgeInsets.fromLTRB(20, 0, 20, 24),
            sliver: SliverToBoxAdapter(
              child: Wrap(
                spacing: 8,
                runSpacing: 5,
                children: [
                  for (final tag in tags)
                    ActionChip(
                      avatar: const Icon(Icons.tag_rounded, size: 17),
                      label: Text('$tag  ·  ${groups[tag]}'),
                      onPressed: () => _select(_Tab.tags, tag: tag),
                    ),
                ],
              ),
            ),
          )
        else if (notes.isEmpty || showTags)
          SliverPadding(
            padding: const EdgeInsets.symmetric(horizontal: 20),
            sliver: SliverToBoxAdapter(
              child: _Empty(
                icon: archived
                    ? Icons.archive_outlined
                    : showTags
                    ? Icons.tag_rounded
                    : Icons.sticky_note_2_outlined,
                title: message,
                description: showTags
                    ? tr(
                        context,
                        '在笔记里输入 #标签 即可分类。',
                        'Use #tags in a memo to organize it.',
                      )
                    : timeline && search.isEmpty && _day == null
                    ? tr(
                        context,
                        '写下第一个想法，开始你的时间线。',
                        'Write your first thought to start your timeline.',
                      )
                    : null,
              ),
            ),
          )
        else
          SliverPadding(
            padding: EdgeInsets.fromLTRB(20, 0, 20, timeline ? 98 : 20),
            sliver: SliverList.separated(
              itemCount: notes.length,
              itemBuilder: (context, index) => MemoCard(
                key: ValueKey(notes[index].id),
                memo: notes[index],
                book: book,
                onTag: (tag) {
                  if (archived) {
                    setState(() => _tag = tag);
                  } else {
                    _select(_Tab.tags, tag: tag);
                  }
                },
              ),
              separatorBuilder: (_, _) => const SizedBox(height: 10),
            ),
          ),
      ],
    );
    return book.account == null
        ? content
        : RefreshIndicator(onRefresh: book.sync, child: content);
  }

  Widget _publicFeed(String heading) => FutureBuilder<List<Memo>>(
    future: _explore,
    builder: (context, snapshot) {
      final data = snapshot.data ?? [];
      return RefreshIndicator(
        onRefresh: () async {
          setState(() => _explore = book.explore());
          try {
            await _explore;
          } catch (_) {}
        },
        child: ListView.builder(
          physics: const AlwaysScrollableScrollPhysics(),
          padding: const EdgeInsets.fromLTRB(20, 10, 20, 20),
          itemCount: data.isEmpty ? 2 : data.length + 1,
          itemBuilder: (context, index) {
            if (index == 0) {
              return Padding(
                padding: const EdgeInsets.only(bottom: 14),
                child: Text(
                  heading,
                  style: Theme.of(context).textTheme.headlineSmall?.copyWith(
                    fontWeight: FontWeight.w700,
                  ),
                ),
              );
            }
            if (data.isEmpty) {
              if (snapshot.connectionState == ConnectionState.waiting) {
                return const Padding(
                  padding: EdgeInsets.all(24),
                  child: Center(child: CircularProgressIndicator()),
                );
              }
              return _Empty(
                icon: Icons.explore_outlined,
                title: snapshot.hasError
                    ? tr(context, '暂时无法加载公开笔记', 'Could not load shared memos')
                    : tr(context, '没有可见的公开笔记', 'No shared memos'),
              );
            }
            return Padding(
              padding: const EdgeInsets.only(bottom: 10),
              child: MemoCard(
                memo: data[index - 1],
                book: book,
                readOnly: true,
              ),
            );
          },
        ),
      );
    },
  );
}

class _Empty extends StatelessWidget {
  const _Empty({required this.icon, required this.title, this.description});
  final IconData icon;
  final String title;
  final String? description;
  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    return Card(
      child: Padding(
        padding: const EdgeInsets.symmetric(vertical: 33, horizontal: 20),
        child: Center(
          child: Column(
            spacing: 9,
            children: [
              Icon(icon, size: 35, color: theme.colorScheme.primary),
              Text(
                title,
                textAlign: TextAlign.center,
                style: theme.textTheme.titleMedium?.copyWith(
                  fontWeight: FontWeight.w700,
                ),
              ),
              if (description != null)
                Text(
                  description!,
                  textAlign: TextAlign.center,
                  style: TextStyle(color: theme.colorScheme.onSurfaceVariant),
                ),
            ],
          ),
        ),
      ),
    );
  }
}

class _ActivityPanel extends StatelessWidget {
  const _ActivityPanel({
    required this.name,
    required this.memos,
    required this.selected,
    required this.onDay,
  });
  final String name;
  final List<Memo> memos;
  final DateTime? selected;
  final ValueChanged<DateTime> onDay;

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    final dark = theme.brightness == Brightness.dark;
    final panel = dark ? const Color(0xff284638) : const Color(0xff224635);
    const ink = Color(0xfff1f5e8);
    const fade = Color(0xffbdd3c2);
    const accent = Color(0xffd6e8a8);
    final now = DateTime.now();
    final days = List.generate(
      28,
      (index) => DateTime(now.year, now.month, now.day - 27 + index),
    );
    final counts = <DateTime, int>{};
    for (final memo in memos) {
      counts.update(
        DateUtils.dateOnly(memo.created.toLocal()),
        (value) => value + 1,
        ifAbsent: () => 1,
      );
    }
    final locale = Localizations.localeOf(context).toLanguageTag();
    final thisMonth = memos
        .where((memo) => DateUtils.isSameMonth(memo.created.toLocal(), now))
        .length;
    return Container(
      padding: const EdgeInsets.fromLTRB(20, 17, 20, 16),
      decoration: BoxDecoration(
        color: panel,
        borderRadius: BorderRadius.circular(27),
        gradient: LinearGradient(
          colors: [panel, Color.lerp(panel, Colors.black, .18)!],
          begin: Alignment.topLeft,
          end: Alignment.bottomRight,
        ),
      ),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Row(
            spacing: 8,
            children: [
              const Icon(Icons.book_outlined, size: 17, color: accent),
              Expanded(
                child: Text(
                  name,
                  maxLines: 1,
                  overflow: TextOverflow.ellipsis,
                  style: theme.textTheme.labelLarge?.copyWith(color: fade),
                ),
              ),
              Text(
                DateFormat.MMMd(locale).format(now),
                style: theme.textTheme.labelMedium?.copyWith(color: fade),
              ),
            ],
          ),
          const SizedBox(height: 13),
          Row(
            children: [
              Expanded(
                child: Text(
                  tr(context, '写作记录', 'Writing activity'),
                  style: theme.textTheme.headlineSmall?.copyWith(
                    color: ink,
                    fontWeight: FontWeight.w700,
                    letterSpacing: -.55,
                  ),
                ),
              ),
              Text(
                tr(context, '本月 $thisMonth 条', '$thisMonth this month'),
                style: theme.textTheme.labelMedium?.copyWith(color: accent),
              ),
            ],
          ),
          const SizedBox(height: 13),
          for (var row = 0; row < 2; row++)
            Padding(
              padding: EdgeInsets.only(bottom: row == 0 ? 4 : 0),
              child: Row(
                spacing: 4,
                children: [
                  for (final day in days.skip(row * 14).take(14))
                    Expanded(
                      child: Tooltip(
                        message:
                            '${DateFormat.MMMd(locale).format(day)} · ${counts[day] ?? 0}',
                        child: InkWell(
                          onTap: () => onDay(day),
                          borderRadius: BorderRadius.circular(5),
                          child: AnimatedContainer(
                            duration: const Duration(milliseconds: 140),
                            height: 21,
                            decoration: BoxDecoration(
                              color: switch (counts[day] ?? 0) {
                                0 => const Color(0xff476456),
                                1 => const Color(0xff779b76),
                                2 => const Color(0xffa4c38c),
                                _ => accent,
                              },
                              borderRadius: BorderRadius.circular(4),
                              border: DateUtils.isSameDay(day, selected)
                                  ? Border.all(color: Colors.white, width: 2)
                                  : null,
                            ),
                          ),
                        ),
                      ),
                    ),
                ],
              ),
            ),
          const SizedBox(height: 8),
          Row(
            mainAxisAlignment: MainAxisAlignment.spaceBetween,
            children: [
              Text(
                tr(context, '近 28 天', 'Last 28 days'),
                style: theme.textTheme.labelSmall?.copyWith(color: fade),
              ),
              Text(
                tr(context, '今天', 'Today'),
                style: theme.textTheme.labelSmall?.copyWith(color: fade),
              ),
            ],
          ),
        ],
      ),
    );
  }
}
