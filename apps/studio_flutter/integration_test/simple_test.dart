import 'package:flutter/foundation.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:integration_test/integration_test.dart';
import 'package:studio_flutter/main.dart';
import 'package:studio_flutter/src/platform/android_capability_api.g.dart';
import 'package:studio_flutter/src/rust/api/core.dart' as core;
import 'package:studio_flutter/src/rust/frb_generated.dart';

void expectInvalidInput(void Function() action) {
  try {
    action();
    fail('malformed input must be rejected');
  } on core.BridgeError catch (error) {
    expect(error.code, core.BridgeErrorCode.invalidInput);
  }
}

void main() {
  IntegrationTestWidgetsFlutterBinding.ensureInitialized();
  setUpAll(() async => await RustLib.init());
  setUp(() => core.cleanupFinishedOperations());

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

  test('FRB operation lifecycle is deterministic and bounded', () async {
    expectInvalidInput(() => core.cancelOperation(operationId: ''));
    expectInvalidInput(() => core.beginOperation(operationId: ''));
    try {
      await core.cooperativeProbe(
        operationId: 'not-begun',
        durationMs: 10,
        timeoutMs: 20,
      );
      fail('execution without begin must be rejected');
    } on core.BridgeError catch (error) {
      expect(error.code, core.BridgeErrorCode.invalidInput);
    }

    expect(core.cancelOperation(operationId: 'pre-cancelled'), isTrue);
    try {
      core.beginOperation(operationId: 'pre-cancelled');
      fail('pre-cancelled operation must not start');
    } on core.BridgeError catch (error) {
      expect(error.code, core.BridgeErrorCode.cancelled);
    }
    expect(core.cancelOperation(operationId: 'pre-cancelled'), isTrue);

    final begun = core.beginOperation(operationId: 'duplicate-active');
    expect(begun.state, core.OperationLifecycleStateDto.running);
    try {
      core.beginOperation(operationId: 'duplicate-active');
      fail('duplicate active operation id must conflict');
    } on core.BridgeError catch (error) {
      expect(error.code, core.BridgeErrorCode.conflict);
    }
    expect(core.cancelOperation(operationId: 'duplicate-active'), isTrue);
    try {
      await core.cooperativeProbe(
        operationId: 'duplicate-active',
        durationMs: 100,
        timeoutMs: 1000,
      );
      fail('operation cancelled before execution must not run');
    } on core.BridgeError catch (error) {
      expect(error.code, core.BridgeErrorCode.cancelled);
    }
    expect(
      core.operationLifecycleStatus(operationId: 'duplicate-active').state,
      core.OperationLifecycleStateDto.cancelled,
    );

    // A 1 ms timeout inside a 100 ms scheduled workload proves elapsed monotonic
    // deadline enforcement even when the first asynchronous step is delayed beyond
    // the planned start instant; planned tick counts alone would incorrectly pass.
    core.beginOperation(operationId: 'timeout-probe');
    try {
      await core.cooperativeProbe(
        operationId: 'timeout-probe',
        durationMs: 100,
        timeoutMs: 1,
      );
      fail('operation must enforce its timeout');
    } on core.BridgeError catch (error) {
      expect(error.code, core.BridgeErrorCode.deadlineExceeded);
    }
    expect(
      core.operationLifecycleStatus(operationId: 'timeout-probe').state,
      core.OperationLifecycleStateDto.timedOut,
    );

    core.beginOperation(operationId: 'completion-ordering');
    final completed = await core.cooperativeProbe(
      operationId: 'completion-ordering',
      durationMs: 20,
      timeoutMs: 1000,
    );
    expect(completed.completedSteps, 2);
    expect(
      core.operationLifecycleStatus(operationId: 'completion-ordering').state,
      core.OperationLifecycleStateDto.completed,
    );
    expect(core.cancelOperation(operationId: 'completion-ordering'), isFalse);
    try {
      core.beginOperation(operationId: 'completion-ordering');
      fail('terminal operation ids must not be silently reused');
    } on core.BridgeError catch (error) {
      expect(error.code, core.BridgeErrorCode.conflict);
    }

    core.beginOperation(operationId: 'concurrent-a');
    core.beginOperation(operationId: 'concurrent-b');
    final concurrent = await Future.wait([
      core.cooperativeProbe(
        operationId: 'concurrent-a',
        durationMs: 20,
        timeoutMs: 1000,
      ),
      core.cooperativeProbe(
        operationId: 'concurrent-b',
        durationMs: 20,
        timeoutMs: 1000,
      ),
    ]);
    expect(concurrent.map((result) => result.cancelled), [false, false]);

    core.beginOperation(operationId: 'same-id-execution-race');
    final raceOutcomes = await Future.wait([
      core
          .cooperativeProbe(
            operationId: 'same-id-execution-race',
            durationMs: 30,
            timeoutMs: 1000,
          )
          .then((_) => 'completed')
          .catchError((Object error) => error is core.BridgeError
              ? error.code.name
              : 'unexpected'),
      core
          .cooperativeProbe(
            operationId: 'same-id-execution-race',
            durationMs: 30,
            timeoutMs: 1000,
          )
          .then((_) => 'completed')
          .catchError((Object error) => error is core.BridgeError
              ? error.code.name
              : 'unexpected'),
    ]);
    expect(raceOutcomes.where((outcome) => outcome == 'completed').length, 1);
    expect(raceOutcomes.where((outcome) => outcome == 'conflict').length, 1);
    expect(
      core.operationLifecycleStatus(operationId: 'same-id-execution-race').state,
      core.OperationLifecycleStateDto.completed,
    );

    core.beginOperation(operationId: 'malformed-start-probe');
    try {
      await core.cooperativeProbe(
        operationId: 'malformed-start-probe',
        durationMs: 0,
        timeoutMs: 1000,
      );
      fail('malformed execution arguments must be rejected');
    } on core.BridgeError catch (error) {
      expect(error.code, core.BridgeErrorCode.invalidInput);
    }
    expect(
      core.operationLifecycleStatus(operationId: 'malformed-start-probe').state,
      core.OperationLifecycleStateDto.cancelled,
    );

    for (var index = 0; index < 32; index++) {
      core.beginOperation(operationId: 'abandoned-capacity-$index');
    }
    try {
      core.beginOperation(operationId: 'capacity-overflow');
      fail('active operation capacity must be bounded');
    } on core.BridgeError catch (error) {
      expect(error.code, core.BridgeErrorCode.resourceExhausted);
      expect(error.retryable, isTrue);
    }
    expect(core.expireAbandonedOperations(maxReservedAgeMs: 0), greaterThanOrEqualTo(32));
    final recovered = core.beginOperation(operationId: 'capacity-recovered');
    expect(recovered.state, core.OperationLifecycleStateDto.running);
    expect(core.expireAbandonedOperations(maxReservedAgeMs: 0), greaterThanOrEqualTo(1));
    expect(core.cleanupFinishedOperations(), greaterThanOrEqualTo(5));
    expect(
      core.operationLifecycleStatus(operationId: 'completion-ordering').state,
      core.OperationLifecycleStateDto.missing,
    );
  });

  testWidgets('UI remains responsive during asynchronous Rust execution', (
    tester,
  ) async {
    await tester.pumpWidget(const StudioFoundationApp());
    await tester.pumpAndSettle();
    core.beginOperation(operationId: 'ui-responsive-probe');
    final pending = core.cooperativeProbe(
      operationId: 'ui-responsive-probe',
      durationMs: 5000,
      timeoutMs: 5000,
    );
    await tester.tap(find.text('Increment counter: 0'));
    await tester.pump();
    expect(find.text('Increment counter: 1'), findsOneWidget);
    expect(core.cancelOperation(operationId: 'ui-responsive-probe'), isTrue);
    try {
      await pending;
      fail('responsive UI probe must be cancelled after the interaction proof');
    } on core.BridgeError catch (error) {
      expect(error.code, core.BridgeErrorCode.cancelled);
    }
  });

  test('FRB contains direct asynchronous panic fault injection', () async {
    var panicContained = false;
    try {
      await core.panicProbe();
    } on core.BridgeError catch (error) {
      panicContained = true;
      expect(error.code, core.BridgeErrorCode.panicContained);
      expect(error.retryable, isFalse);
    }
    expect(panicContained, isTrue, reason: 'panic must be translated across the FFI boundary');
    expect(core.coreVersion(), '0.1.0');
    final validation = core.validateProjectSpec(
      request: const core.ProjectSpecRequest(
        schemaVersion: 1,
        projectId: 'after-panic',
        displayName: 'After panic',
        templateId: 'blank',
      ),
    );
    expect(validation.accepted, isTrue);
  }, skip: defaultTargetPlatform == TargetPlatform.linux
      ? 'Linux Flutter test harness terminates during native Rust panic unwinding; the runtime-verified boundary proof executes on Android and the limitation is explicit'
      : null);

  test('FRB binding overhead is observable without blocking validation', () async {
    final syncWatch = Stopwatch()..start();
    for (var index = 0; index < 100; index++) {
      final validation = core.validateProjectSpec(
        request: const core.ProjectSpecRequest(
          schemaVersion: 1,
          projectId: 'overhead-probe',
          displayName: 'Overhead',
          templateId: 'blank',
        ),
      );
      expect(validation.accepted, isTrue);
    }
    syncWatch.stop();
    core.beginOperation(operationId: 'async-overhead-probe');
    final asyncWatch = Stopwatch()..start();
    await core.cooperativeProbe(
      operationId: 'async-overhead-probe',
      durationMs: 10,
      timeoutMs: 1000,
    );
    asyncWatch.stop();
    // These are diagnostics with intentionally generous ceilings: they detect a
    // synchronous bridge stall or accidental orders-of-magnitude regression without
    // making CI dependent on host timing noise.
    expect(syncWatch.elapsedMilliseconds, lessThan(5000));
    expect(asyncWatch.elapsedMilliseconds, lessThan(5000));
    // ignore: avoid_print
    print(
      'FRB overhead evidence: sync100=${syncWatch.elapsedMicroseconds}us '
      'asyncProbe=${asyncWatch.elapsedMicroseconds}us',
    );
  });

  test('FRB exposes resource scheduling', () async {
    final admission = core.admitWorkload(
      kind: core.WorkloadKindDto.inference,
      requested: const core.ResourceUseDto(memoryMib: 128, cpuMillicores: 500),
      activeHeavy: 1,
      activeUse: const core.ResourceUseDto(memoryMib: 128, cpuMillicores: 500),
      budget: const core.ResourceBudgetDto(
        memoryMib: 1024,
        cpuMillicores: 2000,
        concurrentHeavyWorkloads: 1,
      ),
    );
    expect(admission.decision, core.SchedulerDecisionDto.queue);
  });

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
      try {
        await host.beginCancellableOperation('pigeon-cancel-proof');
        fail('duplicate active Android operation must conflict');
      } on PlatformException catch (error) {
        expect(error.code, 'operation_conflict');
      }
      expect(await host.cancelOperation('pigeon-cancel-proof'), isTrue);
      expect(await host.cancelOperation('pigeon-cancel-proof'), isTrue);
      final status = await host.operationStatus('pigeon-cancel-proof');
      expect(status.state, NativeOperationState.cancelled);
      expect(status.cancelled, isTrue);
      expect(status.active, isFalse);
      expect(status.retained, isTrue);

      expect(await host.cancelOperation('pigeon-pre-cancelled'), isTrue);
      try {
        await host.beginCancellableOperation('pigeon-pre-cancelled');
        fail('pre-cancelled Android operation must not start');
      } on PlatformException catch (error) {
        expect(error.code, 'operation_cancelled');
      }

      await host.beginCancellableOperation('pigeon-complete-proof');
      expect(await host.completeOperation('pigeon-complete-proof'), isTrue);
      expect(await host.cancelOperation('pigeon-complete-proof'), isFalse);
      final completed = await host.operationStatus('pigeon-complete-proof');
      expect(completed.state, NativeOperationState.completed);

      await host.beginCancellableOperation('pigeon-concurrent-a');
      await host.beginCancellableOperation('pigeon-concurrent-b');
      final outcomes = await Future.wait([
        host.completeOperation('pigeon-concurrent-a'),
        host.cancelOperation('pigeon-concurrent-b'),
      ]);
      expect(outcomes, [true, true]);
      expect(
        (await host.operationStatus('pigeon-concurrent-a')).state,
        NativeOperationState.completed,
      );
      expect(
        (await host.operationStatus('pigeon-concurrent-b')).state,
        NativeOperationState.cancelled,
      );

      expect(await host.cleanupFinishedOperations(), greaterThanOrEqualTo(5));
      expect(
        (await host.operationStatus('pigeon-complete-proof')).state,
        NativeOperationState.missing,
      );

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
