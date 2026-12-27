"""GTMB owns tutorial prerequisites, menu selection and canvas observations."""
import os
from pathlib import Path
CONFIG = ('config/gtmb-testlab.cfg', 'testlab', 'enabled', 1048578)
CLIENT_RUNNER = None
CLIENT_WORKSPACE = 'miaotest-client-qa'
CLIENT_METADATA = ('client-launch.json', 'host-helper-compile.json')
CLIENT_TOPOLOGY = 'native-menu-MUI'
EBF_COIL_CASES = ('ebf-coil-replace', 'ebf-coil-replace-baseline')
EBF_COLD_CASE = 'ebf-formed-cold-timing'
EBF_REOPEN_CASE = 'ebf-formed-reopen-timing'
EBF_SHARED_CASE = 'ebf-shared-coils'
EBF_DEMOLITION_PREVIEW_CASE = 'ebf-demolition-preview'
EBF_DEMOLITION_EXECUTION_CASE = 'ebf-demolition-run'
EBF_DEMOLITION_DISCONNECT_CASE = 'ebf-demolition-disconnect'
NATIVE_STRUCTURE_ACTIONS_CASE = 'native-structure-actions'
TEXT_EDITOR_CASE = 'text-editor-v8'
GIANT_CASE = 'giant-native-edit'
VIADUCT_CASE = 'viaduct-showcase'
ISO_CASE = 'iso-projection'
CLIENT_CASES = ('client-ui', VIADUCT_CASE, ISO_CASE, 'world-projection-events', 'gtnl-steam-extruder', 'ebf-actions', *EBF_COIL_CASES, EBF_COLD_CASE, EBF_REOPEN_CASE, EBF_SHARED_CASE,
                EBF_DEMOLITION_PREVIEW_CASE, EBF_DEMOLITION_EXECUTION_CASE, EBF_DEMOLITION_DISCONNECT_CASE,
                NATIVE_STRUCTURE_ACTIONS_CASE, TEXT_EDITOR_CASE, GIANT_CASE,
                'preview-performance',
                'center-construction-timing')
CLIENT_SOURCES = ('tools/testlab/client_qa/GtmbViaductGallery.java',
                  'tools/testlab/client_qa/GtmbViaductSite.java',
                  'tools/testlab/client_qa/GtmbGiantEditController.java',
                  'tools/testlab/client_qa/GtmbClientObservations.java',
                  'tools/testlab/client_qa/GtmbWorldProjectionController.java',
                  'tools/testlab/client_qa/GtmbWorldProjectionProbe.java',
                  'tools/testlab/client_qa/GtmbTextEditorController.java',
                  'tools/testlab/client_qa/GtmbEbfActionsController.java',
                  'tools/testlab/client_qa/GtmbEbfActionsProbe.java')
CLIENT_JVM = BASE_CLIENT_JVM = ('-Dmiaotest.host.observer=miaotest.host.GtmbClientObservations',)


def giant_fixture():
    """Use the operator-selected local pair. No source path or world selector enters the JVM."""
    import hashlib
    import re
    value = os.getenv('GTMB_GIANT_JSON', '')
    source = Path(value)
    cells = os.getenv('GTMB_GIANT_CELLS', '')
    if not (source.is_absolute() and re.fullmatch(r'local_[a-f0-9]{8}(-[a-f0-9]{4}){3}-[a-f0-9]{12}\.json', source.name)
            and re.fullmatch('[1-9][0-9]{0,5}', cells)):
        raise ValueError('Set GTMB_GIANT_JSON to the absolute local_<uuid>.json and GTMB_GIANT_CELLS to its positive cell count')
    def digest(path):
        with path.open('rb') as stream:
            return hashlib.file_digest(stream, 'sha256').hexdigest()
    prefix = '-Dgtmb.testlab.giantNativeEdit.fixture.'
    old_json, old_png = digest(source), digest(source.with_suffix('.png'))
    native = Path(os.getenv('GTMB_GIANT_NATIVE', ''))
    if not native.is_absolute() or native.suffix != '.gtnb' or native.with_suffix('.png') == source.with_suffix('.png'):
        raise ValueError('GTMB_GIANT_NATIVE must name the separate published .gtnb pair, not the legacy source')
    return ('-Dgtmb.testlab.giantNativeEdit=true', '-Dgtmb.localBlueprint.packedAuthoring=false',
            prefix + 'id=' + source.stem, prefix + 'cells=' + cells,
            prefix + 'jsonSha256=' + old_json, prefix + 'pngSha256=' + old_png,
            prefix + 'nativeSha256=' + digest(native), prefix + 'nativePngSha256=' + digest(native.with_suffix('.png')))


def field_5d_mode():
    mode = os.getenv('GTMB_TESTLAB_FIELD_5D', '')
    if mode not in ('', 'capture', 'timing'):
        raise ValueError('GTMB_TESTLAB_FIELD_5D must be capture, timing, or unset')
    if mode and os.getenv('GTMB_TESTLAB_ISO_SITE_ONLY') == '1':
        raise ValueError('Select either field 5D or physical-site-only, not both')
    return mode


def client_mode(args, config, preparing, blockers):
    if args.case == ISO_CASE:
        try:
            field_5d_mode()
        except ValueError as error:
            blockers.append(str(error))
    if args.case in (VIADUCT_CASE, ISO_CASE):
        import host
        if (not preparing or not args.bundle or args.module != 'gtmb' or args.lane != 'client'
                or args.registry.resolve() != host.REGISTRY.resolve() or getattr(args, 'heap_mib', 4096) != 4096
                or any(getattr(args, p, False) for p in
                       ('remote_linux', 'client_plan', 'client_resource_packs', 'spark', 'opis', 'flamegraph'))):
            blockers.append('World projection requires the registered prepared local client, fixed scene and bundle')
    if args.case == GIANT_CASE:
        try:
            giant_fixture()
        except (OSError, ValueError) as error:
            blockers.append(str(error))
    if args.case not in CLIENT_CASES:
        blockers.append('Native client profiles: ' + ', '.join(CLIENT_CASES))
        return None
    return args.case


def client_details(mode):
    global CLIENT_JVM
    # The shared launcher reads the profile tuple immediately after selecting the concrete mode.
    CLIENT_JVM = BASE_CLIENT_JVM
    if mode == ISO_CASE:
        import subprocess
        import sys
        root = Path(__file__).resolve().parents[2]
        generator = root / 'tools/testlab/paris_streets.py'
        streets = root / 'build/Paris/streets.bin'
        if not streets.is_file() or streets.stat().st_mtime_ns < generator.stat().st_mtime_ns:
            subprocess.run([sys.executable, '-B', '-X', 'utf8', str(generator)], cwd=root, check=True,
                           stdout=subprocess.DEVNULL)
        CLIENT_JVM += ('-Dgtmb.testlab.paris.streets=' + str(streets),)
        field_mode = field_5d_mode()
        if field_mode:
            CLIENT_JVM += ('-Dgtmb.testlab.field5d=' + field_mode,)
    if mode in (VIADUCT_CASE, ISO_CASE):
        return {'topology': 'native-integrated-world-' + ('iso' if mode == ISO_CASE else 'viaduct'), 'ownedIntegrated': True,
                'controller': 'miaotest.host.GtmbViaductGallery'}
    if mode == GIANT_CASE:
        CLIENT_JVM += giant_fixture()
        return {'topology': 'native-integrated-giant-blueprint-edit', 'ownedIntegrated': True,
                'controller': 'miaotest.host.GtmbGiantEditController'}
    if mode == TEXT_EDITOR_CASE:
        return {'topology': 'native-integrated-blueprint-text-editor', 'ownedIntegrated': True,
                'businessRecoveryRequired': True, 'controller': 'miaotest.host.GtmbTextEditorController'}
    if mode == NATIVE_STRUCTURE_ACTIONS_CASE:
        return {'topology': 'native-integrated-world-structure-configuration', 'ownedIntegrated': True,
                'businessRecoveryRequired': True, 'controller': 'miaotest.host.GtmbEbfActionsController'}
    if mode == EBF_COLD_CASE:
        return {'topology': 'native-integrated-world-first-formed-controller-open', 'ownedIntegrated': True,
                'businessRecoveryRequired': True, 'controller': 'miaotest.host.GtmbEbfActionsController'}
    if mode == EBF_REOPEN_CASE:
        return {'topology': 'native-integrated-world-formed-controller-reopen', 'ownedIntegrated': True,
                'businessRecoveryRequired': True, 'controller': 'miaotest.host.GtmbEbfActionsController'}
    if mode in (*EBF_COIL_CASES, EBF_SHARED_CASE):
        return {'topology': 'native-integrated-world-GT-coil-replacement', 'ownedIntegrated': True,
                'businessRecoveryRequired': True, 'controller': 'miaotest.host.GtmbEbfActionsController'}
    if mode == EBF_DEMOLITION_PREVIEW_CASE:
        return {'topology': 'native-integrated-world-GT-demolition-preview', 'ownedIntegrated': True,
                'businessRecoveryRequired': True, 'controller': 'miaotest.host.GtmbEbfActionsController'}
    if mode == EBF_DEMOLITION_EXECUTION_CASE:
        return {'topology': 'native-integrated-world-GT-demolition-settlement', 'ownedIntegrated': True,
                'businessRecoveryRequired': True, 'controller': 'miaotest.host.GtmbEbfActionsController'}
    if mode == EBF_DEMOLITION_DISCONNECT_CASE:
        return {'topology': 'native-integrated-world-GT-demolition-disconnect-relogin', 'ownedIntegrated': True,
                'businessRecoveryRequired': True, 'controller': 'miaotest.host.GtmbEbfActionsController'}
    if mode == 'gtnl-steam-extruder':
        return {'topology': 'native-integrated-world-GTNL-steam-extruder', 'ownedIntegrated': True,
                'businessRecoveryRequired': True, 'controller': 'miaotest.host.GtmbEbfActionsController'}
    if mode in ('ebf-actions', 'preview-performance', 'center-construction-timing'):
        return {'topology': 'native-integrated-world-GT-three-actions', 'ownedIntegrated': True,
                'businessRecoveryRequired': True,
                'previewMeasurements': mode == 'preview-performance',
                'retainedBlueprint': mode == 'preview-performance',
                'controller': 'miaotest.host.GtmbEbfActionsController'}
    if mode == 'world-projection-events':
        return {'topology': 'native-integrated-world-GT-events', 'ownedIntegrated': True,
                'controller': 'miaotest.host.GtmbWorldProjectionController'}
    return {}


def extra_changes(root, client, physical):
    if not client:
        return []
    path = Path(root) / 'config/gtmb-editor-guide.properties'
    cutaway = os.getenv('GTMB_TESTLAB_ISO_EDITOR_ONLY') == 'cutaway'
    paired = cutaway and os.getenv('GTMB_TESTLAB_CUTAWAY_FACTORY') == '1'
    return [*[{'path': str(Path(root) / 'config/gtswn' / name), 'kind': 'gtmb-factory-defaults',
               'fixture': 'gtmb/cutaway', 'reason': 'Exercise the factory camera with fresh client preferences, then restore them'}
              for name in ('factory_display_client.cfg', 'factory_controls_client.cfg', 'factory_shortcuts_client.cfg') if paired],
        *[{'path': str(Path(root) / 'config/gtswn' / name), 'kind': 'gtmb-runtime-protected',
           'fixture': 'gtmb/cutaway', 'reason': 'Restore factory configuration and hint state after the paired camera run'}
          for name in ('device_visual_client.cfg', 'factory_dashboard_client.cfg', 'factory_entry_client.cfg',
                       'gtswn.cfg', 'gtswn_ae.cfg', 'gtswn_network.cfg') if paired],
        {'path': str(path), 'kind': 'gtmb-guide-seen', 'fixture': 'gtmb/client-ui',
        'properties': {'tutorial.v2.blueprint': 'skipped', **({'camera.automatic': 'TERRAIN_AND_ROOFS'} if cutaway else {})},
        'reason': 'Temporary normally skipped tutorial prerequisite before preference singleton loads; original progress bytes restored'},
        {'path': str(path) + '.pending', 'kind': 'gtmb-guide-pending', 'fixture': 'gtmb/client-ui',
        'reason': 'Back up original pending middleware before temporarily removing it; restore its exact original existence and bytes'},
        {'path': str(Path(root) / 'config/gtmb-diagnostics.cfg'),
         'kind': 'gtmb-diagnostics-enabled' if os.getenv('GTMB_TESTLAB_DETAILED_DIAGNOSTICS') == '1'
         else 'gtmb-runtime-protected', 'fixture': 'gtmb/center-construction-timing',
         'reason': 'Preserve diagnostics preferences and allow explicit per-run timing checkpoints'},
        *[{'path': str(Path(root) / 'config' / name), 'kind': 'gtmb-runtime-protected', 'fixture': 'gtmb/ebf-actions',
           'reason': 'Back up original UI preferences and native presets; restore original bytes and existence after the client exits'}
          for name in ('gtmb-hologram-ui.properties', 'gtmb-hologram-presets.nbt', 'gtmb-animation.cfg',
                       'gtsr/gtsr.cfg', 'gtsr.cfg')]]


def prepared_bytes(entry, original):
    if entry['kind'] == 'gtmb-runtime-protected':
        return original
    if entry['kind'] == 'gtmb-diagnostics-enabled':
        return b'diagnostics {\n    B:detailedCheckpoints=true\n}\n'
    if entry['kind'] in ('gtmb-guide-pending', 'gtmb-factory-defaults'):
        return None
    # Preserve Java Properties duplicate-key and trailing-continuation semantics.
    properties = entry.get('properties', {'tutorial.v2.blueprint': 'skipped'})
    overrides = ''.join(f'{key}={value}\n' for key, value in properties.items()).encode('ascii')
    return (original or b'') + b'\n\n' + overrides


def recover_world(registry, evidence_root, run_id, execute, case=None, bundle=None, timeout=900):
    import importlib.util
    path = Path(__file__).with_name('ebf_recovery.py')
    spec = importlib.util.spec_from_file_location('gtmb_ebf_recovery', path)
    mod = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(mod)
    return mod.recover_gtmb_world(registry, evidence_root, run_id, execute, case=case, bundle=bundle, timeout=timeout)
