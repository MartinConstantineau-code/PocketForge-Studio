import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:integration_test/integration_test.dart';
import 'package:studio_flutter/main.dart';
import 'package:studio_flutter/src/platform/android_capability_api.g.dart';
import 'package:studio_flutter/src/rust/api/core.dart' as core;
import 'package:studio_flutter/src/rust/frb_generated.dart';
import 'package:flutter/foundation.dart';

void main() {
  IntegrationTestWidgetsFlutterBinding.ensureInitialized();
  setUpAll(() async => await RustLib.init());

  testWidgets('Flutter shell renders Rust validation proof', (tester) async {
    await tester.pumpWidget(const StudioFoundationApp());
    await tester.pumpAndSettle();
    expect(
      find.textContaining('Validated project id: demo-app'),
      findsOneWidget,
    );
    expect(find.textContaining('Rust core version: 0.1.0'), findsOneWidget);
  });

  test('FRB validates typed requests and propagates typed errors', () async {
    final validation = core.validateProjectSpec(
      request: const core.ProjectSpecRequest(
        schemaVersion: 1,
        projectId: 'Demo-App',
        displayName: 'Demo',
        templateId: 'blank',
      ),
    );
    expect(validation.accepted, isTrue);
    expect(validation.normalizedProjectId, 'demo-app');

    try {
      core.validateProjectSpec(
        request: const core.ProjectSpecRequest(
          schemaVersion: 999,
          projectId: 'future',
          displayName: 'Future',
          templateId: 'blank',
        ),
      );
      fail('future schema version must be rejected');
    } on core.BridgeError catch (error) {
      expect(error.code, core.BridgeErrorCode.unsupportedSchemaVersion);
      expect(error.retryable, isFalse);
    }
  });

  test(
    'FRB exposes resource scheduling and cooperative cancellation',
    () async {
      final admission = core.admitWorkload(
        kind: core.WorkloadKindDto.inference,
        requested: const core.ResourceUseDto(
          memoryMib: 128,
          cpuMillicores: 500,
        ),
        activeHeavy: 1,
        activeUse: const core.ResourceUseDto(
          memoryMib: 128,
          cpuMillicores: 500,
        ),
        budget: const core.ResourceBudgetDto(
          memoryMib: 1024,
          cpuMillicores: 2000,
          concurrentHeavyWorkloads: 1,
        ),
      );
      expect(admission.decision, core.SchedulerDecisionDto.queue);

      final pending = core.cooperativeProbe(
        operationId: 'frb-cancel-proof',
        durationMs: 5000,
      );
      await Future<void>.delayed(const Duration(milliseconds: 80));
      expect(core.cancelOperation(operationId: 'frb-cancel-proof'), isTrue);
      try {
        await pending;
        fail('cancelled operation must not complete successfully');
      } on core.BridgeError catch (error) {
        expect(error.code, core.BridgeErrorCode.cancelled);
      }
    },
  );

  test(
    'Pigeon host bridge propagates typed capability errors and cancellation',
    () async {
      if (kIsWeb || defaultTargetPlatform != TargetPlatform.android) {
        return;
      }
      final host = AndroidCapabilityApi();
      final capability = await host.getPlatformCapability();
      expect(capability.secureKeyStore, isTrue);
      expect(capability.nativeCompilation, isFalse);

      expect(
        await host.beginCancellableOperation('pigeon-cancel-proof'),
        'pigeon-cancel-proof',
      );
      expect(await host.cancelOperation('pigeon-cancel-proof'), isTrue);
      final status = await host.operationStatus('pigeon-cancel-proof');
      expect(status.cancelled, isTrue);
      expect(status.active, isFalse);

      try {
        await host.requireCapability('native_compilation');
        fail('unsupported native compilation must be rejected');
      } on PlatformException catch (error) {
        expect(error.code, 'unsupported_capability');
        expect(error.details, 'native_compilation');
      }
    },
  );
}
