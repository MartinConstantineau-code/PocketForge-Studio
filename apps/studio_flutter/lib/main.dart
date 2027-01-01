import 'package:flutter/foundation.dart';
import 'package:flutter/rendering.dart';
import 'package:flutter/services.dart';
import 'package:material_ui/material_ui.dart';
import 'package:studio_flutter/src/platform/android_capability_api.g.dart';
import 'package:studio_flutter/src/rust/api/core.dart' as core;
import 'package:studio_flutter/src/rust/frb_generated.dart';

Future<void> main() async {
  WidgetsFlutterBinding.ensureInitialized();
  // Keep semantic nodes available on every platform. On web this also makes the
  // proof text inspectable by accessibility tools and browser runtime smoke tests.
  RendererBinding.instance.ensureSemantics();
  await RustLib.init();
  runApp(const StudioFoundationApp());
}

class StudioFoundationApp extends StatelessWidget {
  const StudioFoundationApp({super.key});

  @override
  Widget build(BuildContext context) {
    return MaterialApp(
      title: 'PocketForge Studio Foundation',
      theme: ThemeData(
        colorScheme: ColorScheme.fromSeed(seedColor: Colors.teal),
      ),
      home: const FoundationProbeScreen(),
    );
  }
}

class FoundationProof {
  const FoundationProof({
    required this.coreVersion,
    required this.normalizedProjectId,
    required this.schedulerDecision,
    required this.hostSummary,
  });

  final String coreVersion;
  final String normalizedProjectId;
  final String schedulerDecision;
  final String hostSummary;
}

class FoundationProbeScreen extends StatefulWidget {
  const FoundationProbeScreen({super.key});

  @override
  State<FoundationProbeScreen> createState() => _FoundationProbeScreenState();
}

class _FoundationProbeScreenState extends State<FoundationProbeScreen> {
  late final Future<FoundationProof> _proof = _runProof();

  Future<FoundationProof> _runProof() async {
    final validation = core.validateProjectSpec(
      request: const core.ProjectSpecRequest(
        schemaVersion: 1,
        projectId: 'Demo-App',
        displayName: 'Demo',
        templateId: 'blank',
      ),
    );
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

    String hostSummary = 'host bridge not available on this platform';
    if (!kIsWeb && defaultTargetPlatform == TargetPlatform.android) {
      final host = AndroidCapabilityApi();
      final capability = await host.getPlatformCapability();
      final operationId = 'ui-proof-${DateTime.now().microsecondsSinceEpoch}';
      await host.beginCancellableOperation(operationId);
      final cancelled = await host.cancelOperation(operationId);
      var unsupportedPropagated = false;
      try {
        await host.requireCapability('native_compilation');
      } on PlatformException catch (error) {
        unsupportedPropagated = error.code == 'unsupported_capability';
      }
      hostSummary =
          'android keystore=${capability.secureKeyStore}, cancellation=$cancelled, '
          'typedError=$unsupportedPropagated';
    }

    return FoundationProof(
      coreVersion: core.coreVersion(),
      normalizedProjectId: validation.normalizedProjectId,
      schedulerDecision: admission.decision.name,
      hostSummary: hostSummary,
    );
  }

  @override
  Widget build(BuildContext context) {
    return Scaffold(
      appBar: AppBar(
        title: const Text('Experimental shell / Coquille expérimentale'),
      ),
      body: FutureBuilder<FoundationProof>(
        future: _proof,
        builder: (context, snapshot) {
          if (snapshot.hasError) {
            return Center(
              child: Text('foundation probe failed: ${snapshot.error}'),
            );
          }
          final proof = snapshot.data;
          if (proof == null) {
            return const Center(child: CircularProgressIndicator());
          }
          return FoundationProofView(proof: proof);
        },
      ),
    );
  }
}

class FoundationProofView extends StatefulWidget {
  const FoundationProofView({super.key, required this.proof});

  final FoundationProof proof;

  @override
  State<FoundationProofView> createState() => _FoundationProofViewState();
}

class _FoundationProofViewState extends State<FoundationProofView> {
  int _counter = 0;

  @override
  Widget build(BuildContext context) {
    final proof = widget.proof;
    return ListView(
      padding: const EdgeInsets.all(24),
      children: [
        Text(
          'PocketForge Studio foundation probe',
          style: Theme.of(context).textTheme.headlineSmall,
        ),
        const SizedBox(height: 16),
        Text('Rust core version: ${proof.coreVersion}'),
        Text('Validated project id: ${proof.normalizedProjectId}'),
        Text('Scheduler decision: ${proof.schedulerDecision}'),
        Text('Pigeon host bridge: ${proof.hostSummary}'),
        const SizedBox(height: 16),
        TextButton(
          onPressed: () => setState(() => _counter++),
          child: Text('Increment counter: $_counter'),
        ),
        const SizedBox(height: 16),
        const Text(
          'This shell is experimental. The production Android application remains unchanged.',
        ),
      ],
    );
  }
}
