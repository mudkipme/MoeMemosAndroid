import 'package:flutter/material.dart';
import 'package:flutter_markdown_plus/flutter_markdown_plus.dart';
import 'package:url_launcher/url_launcher.dart';

import 'style.dart';

final _taskLine = RegExp(r'^[ \t]*(?:>\s*)*(?:[-+*]|\d+[.)])[ \t]+\[[ xX]\]');
final _fence = RegExp(r'^[ \t]*(?:>\s*)*(`{3,}|~{3,})');

String toggleTask(String content, int index) {
  String? fence;
  var offset = 0;
  for (final line in content.split('\n')) {
    final marker = _fence.firstMatch(line)?[1];
    if (marker != null) {
      if (fence == null) {
        fence = marker;
      } else if (marker.startsWith(fence)) {
        fence = null;
      }
    } else if (fence == null) {
      final match = _taskLine.firstMatch(line);
      if (match != null && index-- == 0) {
        final pos = offset + match.end - 2;
        return content.replaceRange(
          pos,
          pos + 1,
          content[pos] == ' ' ? 'x' : ' ',
        );
      }
    }
    offset += line.length + 1;
  }
  return content;
}

class MemoMarkdown extends StatelessWidget {
  const MemoMarkdown(
    this.content, {
    super.key,
    this.onTask,
    this.selectable = false,
  });
  final String content;
  final ValueChanged<int>? onTask;
  final bool selectable;

  @override
  Widget build(BuildContext context) {
    var taskIndex = 0;
    final theme = Theme.of(context);
    final base = MarkdownStyleSheet.fromTheme(theme);
    return MarkdownBody(
      data: content,
      selectable: selectable,
      styleSheet: base.copyWith(
        p: theme.textTheme.bodyLarge?.copyWith(height: 1.5),
        h1: theme.textTheme.headlineSmall?.copyWith(
          fontWeight: FontWeight.w700,
        ),
        h2: theme.textTheme.titleLarge?.copyWith(fontWeight: FontWeight.w700),
        blockSpacing: 8,
        blockquoteDecoration: BoxDecoration(
          color: theme.colorScheme.secondaryContainer,
          borderRadius: BorderRadius.circular(12),
        ),
      ),
      checkboxBuilder: (checked) {
        final index = taskIndex++;
        return Semantics(
          checked: checked,
          label: tr(context, '待办事项', 'Task'),
          child: InkWell(
            onTap: onTask == null ? null : () => onTask!(index),
            borderRadius: BorderRadius.circular(8),
            child: Padding(
              padding: const EdgeInsets.all(5),
              child: Icon(
                checked
                    ? Icons.check_box_rounded
                    : Icons.check_box_outline_blank_rounded,
                color: theme.colorScheme.primary,
                size: 21,
              ),
            ),
          ),
        );
      },
      imageBuilder: (uri, _, alt) {
        if (!{'https', 'http'}.contains(uri.scheme)) {
          return const SizedBox.shrink();
        }
        return ClipRRect(
          borderRadius: BorderRadius.circular(12),
          child: Image.network(
            uri.toString(),
            height: 200,
            fit: BoxFit.contain,
            semanticLabel: alt,
            errorBuilder: (_, _, _) => const Icon(Icons.broken_image_outlined),
          ),
        );
      },
      onTapLink: (_, href, _) async {
        final uri = Uri.tryParse(href ?? '');
        if (uri == null || !{'http', 'https', 'mailto'}.contains(uri.scheme)) {
          return;
        }
        try {
          await launchUrl(uri, mode: LaunchMode.externalApplication);
        } catch (_) {
          if (context.mounted) {
            notice(context, tr(context, '无法打开链接', 'Could not open link'));
          }
        }
      },
    );
  }
}
