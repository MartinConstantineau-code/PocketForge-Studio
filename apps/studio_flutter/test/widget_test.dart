import 'package:flutter_test/flutter_test.dart';
import 'package:material_ui/material_ui.dart';
import 'package:studio_flutter/main.dart';

void main() {
  testWidgets('foundation proof view renders typed evidence', (tester) async {
    await tester.pumpWidget(
      const MaterialApp(
        home: FoundationProofView(
          proof: FoundationProof(
            coreVersion: '0.1.0',
            normalizedProjectId: 'demo-app',
            schedulerDecision: 'queue',
            hostSummary: 'test host',
          ),
        ),
      ),
    );
    expect(find.text('Rust core version: 0.1.0'), findsOneWidget);
    expect(find.text('Validated project id: demo-app'), findsOneWidget);
    expect(find.text('Scheduler decision: queue'), findsOneWidget);
    expect(find.text('Pigeon host bridge: test host'), findsOneWidget);
  });
}
