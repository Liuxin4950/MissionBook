import 'dart:typed_data';

import 'package:flutter/material.dart';

import '../../application/backup/backup_service.dart';
import '../../application/settings/app_device.dart';
import '../../core/layout/app_layout.dart';
import '../../core/theme/app_metrics.dart';
import '../widgets/app_section_card.dart';
import '../widgets/app_section_header.dart';
import '../widgets/app_top_bar.dart';
import '../widgets/data_export_card.dart';
import '../widgets/page_surface.dart';
import 'backup_restore_card.dart';

/// 软件设置与助手共用的完整备份页面。
class DataBackupPage extends StatelessWidget {
  const DataBackupPage({
    super.key,
    required this.backup,
    required this.device,
    this.selectBackup,
  });
  final BackupExporter backup;
  final AppDevice device;
  final Future<Uint8List?> Function()? selectBackup;
  @override
  Widget build(BuildContext context) => Scaffold(
    appBar: const AppTopBar(title: '数据备份'),
    body: SafeArea(
      top: false,
      child: Center(
        child: ConstrainedBox(
          constraints: BoxConstraints(
            maxWidth: pageContentMaxWidth(context, AppLayout.maxPageWidth),
          ),
          child: ListView(
            padding: AppLayout.pagePadding(context),
            children: [
              AppSectionCard(
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    const AppSectionHeader('完整本地备份'),
                    const SizedBox(height: AppMetrics.spaceMd),
                    Text(
                      '任务、目标、记录、材料、记忆与助手会话',
                      style: Theme.of(context).textTheme.bodyLarge,
                    ),
                    const SizedBox(height: AppMetrics.spaceSm),
                    Text(
                      '可选助手设置（含 API Key）、个人偏好和语音模型；未选项保留本机值。',
                      style: Theme.of(context).textTheme.bodyMedium,
                    ),
                    const SizedBox(height: AppMetrics.spaceSm),
                    Text(
                      '备份 ZIP 未加密，请勿公开分享或上传到不受控的位置。',
                      style: Theme.of(context).textTheme.bodyMedium?.copyWith(
                        color: Theme.of(context).colorScheme.error,
                      ),
                    ),
                  ],
                ),
              ),
              const SizedBox(height: AppMetrics.spaceLg),
              DataExportCard(backup: backup, device: device),
              if (backup case final BackupRestorer restorer) ...[
                const SizedBox(height: AppMetrics.spaceLg),
                BackupRestoreCard(
                  restorer: restorer,
                  selectBackup: selectBackup,
                ),
              ],
            ],
          ),
        ),
      ),
    ),
  );
}
