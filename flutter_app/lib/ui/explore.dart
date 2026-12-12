import 'dart:async';

import 'package:flutter/material.dart';

import '../data/memo.dart';
import '../data/memos_api.dart';
import '../data/notebook.dart';
import 'memo_card.dart';
import 'style.dart';

class ExploreFeed extends StatefulWidget {
  const ExploreFeed({
    super.key,
    required this.book,
    required this.openSettings,
  });

  final Notebook book;
  final VoidCallback openSettings;

  @override
  State<ExploreFeed> createState() => _ExploreFeedState();
}

class _ExploreFeedState extends State<ExploreFeed> {
  final _memos = <String, Memo>{};
  final _usedCursors = <String>{};
  String? _next;
  bool _loading = false;
  Object? _error;

  @override
  void initState() {
    super.initState();
    if (widget.book.account != null) unawaited(_load(refresh: true));
  }

  Future<void> _load({bool refresh = false}) async {
    if (_loading || (!refresh && _next == null)) return;
    final cursor = refresh ? null : _next;
    setState(() {
      _loading = true;
      _error = null;
    });
    try {
      final page = await widget.book.explore(cursor);
      if (!mounted) return;
      setState(() {
        if (refresh) {
          _memos.clear();
          _usedCursors.clear();
        }
        if (cursor != null) _usedCursors.add(cursor);
        _next = _usedCursors.contains(page.next) ? null : page.next;
        for (final memo in page.memos) {
          _memos[memo.id] = memo;
        }
      });
    } catch (error) {
      if (mounted) setState(() => _error = error);
    } finally {
      if (mounted) setState(() => _loading = false);
    }
  }

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    final connected = widget.book.account != null;
    final notes = _memos.values.toList();
    return RefreshIndicator(
      onRefresh: () => connected ? _load(refresh: true) : Future.value(),
      child: NotificationListener<ScrollUpdateNotification>(
        onNotification: (event) {
          if (event.depth == 0 &&
              event.metrics.extentAfter < 240 &&
              _next != null &&
              !_loading &&
              _error == null) {
            WidgetsBinding.instance.addPostFrameCallback((_) {
              if (mounted) unawaited(_load());
            });
          }
          return false;
        },
        child: ListView.builder(
          physics: const AlwaysScrollableScrollPhysics(),
          padding: const EdgeInsets.fromLTRB(20, 10, 20, 20),
          itemCount: notes.length + 2,
          itemBuilder: (context, index) {
            if (index == 0) {
              return Padding(
                padding: const EdgeInsets.only(bottom: 14),
                child: Text(
                  tr(context, '发现', 'Explore'),
                  style: theme.textTheme.headlineSmall?.copyWith(
                    fontWeight: FontWeight.w700,
                  ),
                ),
              );
            }
            if (index <= notes.length) {
              final memo = notes[index - 1];
              return Padding(
                key: ValueKey(memo.id),
                padding: const EdgeInsets.only(bottom: 10),
                child: MemoCard(memo: memo, book: widget.book, readOnly: true),
              );
            }
            if (!connected) {
              return Card(
                child: Padding(
                  padding: const EdgeInsets.all(24),
                  child: Column(
                    spacing: 12,
                    children: [
                      Icon(
                        Icons.explore_outlined,
                        size: 36,
                        color: theme.colorScheme.primary,
                      ),
                      Text(
                        tr(
                          context,
                          '连接 Memos 服务器后，可在这里浏览公开和账号可见的笔记。',
                          'Connect to Memos to browse public and shared memos.',
                        ),
                        textAlign: TextAlign.center,
                      ),
                      FilledButton(
                        onPressed: widget.openSettings,
                        child: Text(tr(context, '前往设置', 'Open settings')),
                      ),
                    ],
                  ),
                ),
              );
            }
            if (_loading) {
              return const Padding(
                padding: EdgeInsets.all(24),
                child: Center(child: CircularProgressIndicator()),
              );
            }
            if (_error != null) {
              final unauthorized = switch (_error) {
                MemosException(status: 401 || 403) => true,
                _ => false,
              };
              return Column(
                spacing: 8,
                children: [
                  Text(
                    unauthorized
                        ? tr(
                            context,
                            '请检查访问令牌或服务器权限',
                            'Check your access token or server permissions',
                          )
                        : tr(
                            context,
                            '暂时无法加载公开笔记',
                            'Could not load shared memos',
                          ),
                  ),
                  TextButton(
                    onPressed: unauthorized
                        ? widget.openSettings
                        : () => _load(refresh: _next == null),
                    child: Text(
                      unauthorized
                          ? tr(context, '前往设置', 'Open settings')
                          : tr(context, '重试', 'Retry'),
                    ),
                  ),
                ],
              );
            }
            if (_next != null) {
              return Center(
                child: TextButton(
                  onPressed: _load,
                  child: Text(tr(context, '加载更多', 'Load more')),
                ),
              );
            }
            return notes.isEmpty
                ? Center(
                    child: Text(tr(context, '没有可见的公开笔记', 'No shared memos')),
                  )
                : const SizedBox.shrink();
          },
        ),
      ),
    );
  }
}
