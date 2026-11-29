#!/usr/bin/env python3
"""Validate the approved code-review fixes and signed B889 -> B890 upgrade."""
import hashlib
import json
import os
import re
from pathlib import Path
import subprocess
import sys
import xml.etree.ElementTree as ET
import zipfile

ROOT = Path(__file__).resolve().parents[1]
BASE = '76b2a9d7e665600e28a382f6ae93c680b7618456'
BASE_APK_SHA = 'f59b1868632cff7bc46f845f7895d82922ff658185a6676c483bb2f784a396d6'
REVIEW_COMMIT = '40fb4a5ace4820ba30da53781ae1164bac7303f3'
CERT = 'b70d1c964fb4e59c6bc44aee694e25dd893fa77eb877a4b29646cf33786e3e99'
REVIEWED = {
    "app/src/main/java/com/izzyan/sgdeliveryplanner/AppUpdateChecker.kt": "9eed78ffddc7a5e2b855dd491186ae11d013d89773467aa4956e4a778cde74c6",
    "app/src/main/java/com/izzyan/sgdeliveryplanner/BoundedInput.kt": "84e1631819dabf820c08525cb789168d1e627ed58337e9d9a09dbdba1da4b4ae",
    "app/src/main/java/com/izzyan/sgdeliveryplanner/CameraSafetyStore.kt": "554c5fba6bf14396dd3b5e179d88e0731035868ce8321e079694a55a1441da55",
    "app/src/main/java/com/izzyan/sgdeliveryplanner/Data.kt": "981c298e6863aef96cfd087c713f82d15606947fcd08255d12d60dacfbee1183",
    "app/src/main/java/com/izzyan/sgdeliveryplanner/DeliveryStatusStamps.kt": "6d43bde84c8f56e9fe28d220b8fd59b605e9778e698d9d6e8ed6a287af9b34ab",
    "app/src/main/java/com/izzyan/sgdeliveryplanner/HistoryBackup.kt": "d3138425d269bf914b0cdb9203f4d1e0ab68c40902c5f0efe365f51b10a209bd",
    "app/src/main/java/com/izzyan/sgdeliveryplanner/MainActivity.kt": "3a3daee0b4d583b1fd03f0f95091dac48d1093f5823491b0853c0fdf2a9d36cc",
    "app/src/main/java/com/izzyan/sgdeliveryplanner/OfflineMapPackageManager.kt": "4b00ad41cbe879fae2d77b01867f29740ee999179aeb93f7b117de062e754cb5",
    "app/src/main/java/com/izzyan/sgdeliveryplanner/Payment.kt": "e789975eab0dd610a33ce38e72d9a9c44c919ec169e0f94ebec7c144b07e5336",
    "app/src/main/java/com/izzyan/sgdeliveryplanner/PaymentTaxOverrideLedger.kt": "98c474cae6188ce29cd5e49d6c1321e22cf0ade3e8de38faee3c798189737d82",
    "app/src/main/java/com/izzyan/sgdeliveryplanner/RoadSpeedStore875.kt": "256f6679cd6e3bea0aa1ecb132dc5756716ed5060a4e4a80725ce73947f0e1af",
    "app/src/main/java/com/izzyan/sgdeliveryplanner/StartLocation.kt": "e54cca999a5fb2132cd5fef744d0c0d9b99dcac791654d5cef8e832f36550c0e",
    "app/src/main/java/com/izzyan/sgdeliveryplanner/UserDataWriteLock.kt": "be0ecb1047e252e00c046fa37c81a603700f21dbeff98166fe4bcbf8c9c462bf",
    "app/src/test/java/com/izzyan/sgdeliveryplanner/BoundedInputTest.kt": "d280833dd89040b3b28f9f725ea955dfdd4e86d32ef66a8845ffdd079c1db492",
    "app/src/test/java/com/izzyan/sgdeliveryplanner/CameraSafetyRemoteLimitTest.kt": "529d157e4fb3dc1ed83689e3fa8265d6d5cc231bfef0dada3e9f9ff6e633910b",
    "app/src/test/java/com/izzyan/sgdeliveryplanner/DeliveryStatusStamps889Test.kt": "61336b239f6e2914603c0c09eb63197a6c2ffc368e25366e3b9c2c914b721356",
    "app/src/test/java/com/izzyan/sgdeliveryplanner/DeliveryTimeFormattingTest.kt": "f1e3fc6a93d693a6273e5b81bda08a7eda8bef66d47c7789e0cef35a8ddaf785",
    "app/src/test/java/com/izzyan/sgdeliveryplanner/HistoryBackupTest.kt": "f4549225fa694d4b174c16af418e16dfe55f0f1627bb44e31151cbe327affd4c",
    "app/src/test/java/com/izzyan/sgdeliveryplanner/OfflineMapMetadataLimitTest.kt": "9870e15bb6c6abb5cca30302684eb692022879ce49f6fec368df149c523c6418",
    "app/src/test/java/com/izzyan/sgdeliveryplanner/OneMapLookupTest.kt": "9a559d27056383394a006c414934138664f3381d4ad26122d2bd41976f7bdc0c",
    "app/src/test/java/com/izzyan/sgdeliveryplanner/PaymentTaxOverride833Test.kt": "0b4c7e8490027e12a8c6b7069c27bd7c829d6ad8ef009d04b7246d64415eaeb0",
    "app/src/test/java/com/izzyan/sgdeliveryplanner/RoadSpeedStore875Test.kt": "4bf60c62c18a78208baf7bbb3c126648d0aabb78052a53fd364b0db978996bcc"
}


def sha(data):
    return hashlib.sha256(data).hexdigest()


def gitfile(path):
    return subprocess.check_output(['git', 'show', BASE + ':' + path], cwd=ROOT)


def source():
    metadata = {'app/build.gradle.kts', 'app/src/debug/res/values/strings.xml',
                'scripts/verify_b890_official.py', '.github/workflows/publish-b890-official.yml',
                'docs/BUILD_890_OFFICIAL.md'}
    changed = set(subprocess.check_output(
        ['git', 'diff', '--name-only', BASE, 'HEAD'], cwd=ROOT, text=True).splitlines())
    assert changed <= set(REVIEWED) | metadata, sorted(changed - set(REVIEWED) - metadata)
    for path, expected in REVIEWED.items():
        assert sha((ROOT / path).read_bytes()) == expected, path
    build = gitfile('app/build.gradle.kts').decode().replace(
        'versionCode = 98; versionName = "1.4.78-b889"',
        'versionCode = 99; versionName = "1.4.79-b890"')
    assert (ROOT / 'app/build.gradle.kts').read_text() == build
    debug = gitfile('app/src/debug/res/values/strings.xml').decode().replace('B889 TESTING', 'B890 TESTING')
    assert (ROOT / 'app/src/debug/res/values/strings.xml').read_text() == debug
    for name in ['delivered.png', 'on_hold.png', 'pending.png']:
        path = 'app/src/main/assets/status_stamps/' + name
        assert (ROOT / path).read_bytes() == gitfile(path), name
    fixture = 'app/src/test/resources/status-stamps/approved-ui.json'
    assert (ROOT / fixture).read_bytes() == gitfile(fixture)
    database = (ROOT / 'app/src/main/java/com/izzyan/sgdeliveryplanner/Data.kt').read_text()
    assert 'version=1,exportSchema=false' in database
    assert (ROOT / 'app/src/main/AndroidManifest.xml').read_bytes() == gitfile('app/src/main/AndroidManifest.xml')
    return {'baselineCommit': BASE, 'approvedReviewCommit': REVIEW_COMMIT,
            'reviewedFixFilesMatched': len(REVIEWED), 'originalStatusPngsUnchanged': 3,
            'approvedGoldenHashesUnchanged': True, 'userDatabaseSchemaVersion': 1,
            'packagePermissionsAndProviderConfigurationUnchanged': True}


def assets(archive):
    return {name for name in archive.namelist() if name.startswith('assets/')
            and not name.endswith('/') and not name.startswith('assets/dexopt/')}


def restore(base):
    assert sha(Path(base).read_bytes()) == BASE_APK_SHA
    with zipfile.ZipFile(base) as archive:
        names = assets(archive)
        assert len(names) == 439
        for name in names:
            assert '..' not in Path(name).parts
            dest = ROOT / 'app/src/main' / name
            dest.parent.mkdir(parents=True, exist_ok=True)
            dest.write_bytes(archive.read(name))
    print('Restored all 439 byte-identical B889 Official application assets.')


def verify(base, apk, output, signed=False):
    output = Path(output)
    output.mkdir(parents=True, exist_ok=True)
    audit = source()
    assert sha(Path(base).read_bytes()) == BASE_APK_SHA
    with zipfile.ZipFile(base) as old, zipfile.ZipFile(apk) as new:
        assert new.testzip() is None
        original = assets(old)
        assert len(original) == 439 and assets(new) == original
        assert all(old.read(name) == new.read(name) for name in original)
        assert sum(name.endswith('.mp3') for name in original) == 209
        assert sum(name.endswith('.pcm') for name in original) == 209
        abis = sorted({name.split('/')[1] for name in new.namelist()
                       if name.startswith('lib/') and name.endswith('.so')})
        previous_abis = sorted({name.split('/')[1] for name in old.namelist()
                                if name.startswith('lib/') and name.endswith('.so')})
        assert abis == previous_abis and {'arm64-v8a', 'armeabi-v7a'} <= set(abis)
        dex = b''.join(new.read(name) for name in new.namelist()
                       if name.startswith('classes') and name.endswith('.dex'))
        previous_dex = b''.join(old.read(name) for name in old.namelist()
                                if name.startswith('classes') and name.endswith('.dex'))
        generated_db = (ROOT / 'app/build/generated/ksp/release/kotlin/com/izzyan/sgdeliveryplanner/PlannerDb_Impl.kt').read_text()
        identity_match = re.search(r'RoomOpenDelegate\(1, "([a-f0-9]{32})"', generated_db)
        assert identity_match is not None
        database_identity = identity_match.group(1)
        assert database_identity.encode() in previous_dex and database_identity.encode() in dex
        for marker in [b'SnapshotIdentity', b'BoundedInputKt', b'UserDataWriteLock',
                       b'DeliveryStatusStampArtwork', b'status_stamps/']:
            assert marker in dex, marker
    reports = list((ROOT / 'app/build/test-results/testDebugUnitTest').glob('TEST-*.xml'))
    assert reports
    tests = {key: 0 for key in ['tests', 'failures', 'errors', 'skipped']}
    for report in reports:
        record = ET.parse(report).getroot()
        for key in tests:
            tests[key] += int(record.get(key, 0))
    assert tests == dict(tests=748, failures=0, errors=0, skipped=0), tests
    ui = json.loads((ROOT / 'app/build/reports/b889-status-stamps/B889-runtime-ui-verification.json').read_text())
    assert ui['result'] == 'PASS' and len(ui['cases']) == 18
    assert all(case['approvedPixelsMatch'] for case in ui['cases'])
    lint = ET.parse(ROOT / 'app/build/reports/lint-results-debug.xml').getroot()
    assert not [issue for issue in lint.findall('issue') if issue.get('severity') in ('Error', 'Fatal')]
    tools = Path(os.environ['ANDROID_HOME']) / 'build-tools/36.0.0'
    badging = subprocess.check_output([str(tools / 'aapt'), 'dump', 'badging', str(apk)], text=True)
    assert "package: name='com.izzyan.sgdeliveryplanner' versionCode='99' versionName='1.4.79-b890'" in badging
    assert "application-label:'SG Delivery'" in badging
    assert 'application-debuggable' not in badging
    if signed:
        signer = str(tools / 'apksigner')
        previous = subprocess.check_output([signer, 'verify', '--print-certs', str(base)], text=True)
        current = subprocess.check_output([signer, 'verify', '--verbose', '--print-certs', str(apk)], text=True)
        needle = 'Signer #1 certificate SHA-256 digest: ' + CERT
        assert needle in previous and needle in current
        (output / 'signing-verification.txt').write_text(current)
        subprocess.run([str(tools / 'zipalign'), '-c', '-P', '16', '4', str(apk)], check=True)
    result = {'result': 'PASS', 'build': 890, 'officialSigned': signed,
              'sourceCommit': os.getenv('GITHUB_SHA') or subprocess.check_output(['git', 'rev-parse', 'HEAD'], cwd=ROOT, text=True).strip(),
              'applicationId': 'com.izzyan.sgdeliveryplanner', 'versionCode': 99, 'versionName': '1.4.79-b890',
              'sourceAudit': audit, 'freshUnitTests': tests, 'approvedRuntimeUiCasesMatched': 18,
              'previousUserDatabaseIdentityRetained': database_identity,
              'originalApplicationAssets': 439, 'originalPandaMp3AndPcmSets': 209,
              'supportedAbis': abis, 'lintErrors': 0,
              'lintWarnings': sum(issue.get('severity') == 'Warning' for issue in lint.findall('issue')),
              'signingCertificate': CERT if signed else None,
              'previousOfficialApkSha256': BASE_APK_SHA,
              'apkSha256': sha(Path(apk).read_bytes()), 'apkBytes': Path(apk).stat().st_size,
              'physicalPhoneUpgradeTested': False, 'physicalDeviceFrameTimesMeasured': False}
    name = 'B890-Official-acceptance.json' if signed else 'B890-candidate-acceptance.json'
    (output / name).write_text(json.dumps(result, indent=2) + '\n')
    if signed:
        report = f'''# SG Delivery B890 Official

Version: **1.4.79-b890**, versionCode **99**. Previous Official: B889 / versionCode 98.
Package: com.izzyan.sgdeliveryplanner.
Source commit: {result['sourceCommit']}.

The user explicitly requested the reviewed fixes and an Official APK.

Applied fixes:
- Road-speed catalogue updates compare snapshot identity fields directly, preventing XOR collisions from retaining old speed limits.
- Backup restore validates ledger merges, rolls back route insertion and metadata on ordinary failures, and cleans up new proof files. Ledger writes are serialized across instances.
- Combined Tax overrides are validated before writing so a merge cannot exceed the readable ledger limit.
- HTTP metadata is read with byte caps; offline ZIP metadata also has an uncompressed-size cap.
- Status stamps fall back to their original reserved area when enlarged text leaves no safe gap.
- Cold status PNG decoding runs on IO; the bounded cache is available without waiting on the decode lock from composition.
- UI comparison tests use an explicit reference date, preserving the runtime date display.

Validation: **748 tests passed**, with zero failures, errors or skips. All **18 approved native card/report renders** matched their existing pixel hashes and dimensions. Lint passed with zero errors and {result['lintWarnings']} advisory warnings. Release packaging, original Official signing certificate, package identity, increasing versionCode and 16KB ZIP alignment were verified.

All **439 B889 application assets** are byte-identical, including the three supplied status PNGs, map/camera/ERP data and the 209 MP3 + 209 PCM Panda Warrior clips. Dependency versions, permissions and provider configuration are unchanged. Room's user database schema remains version 1; no storage clearing or data migration is introduced.

The APK is signed with the original Official certificate and supports updating B889 in place. Install over the existing Official app; keep the existing app installed. A physical-phone upgrade, driving session and frame-time benchmark were not performed. Restore handles ordinary exceptions; cross-store crash recovery would require a durable journal.

APK SHA-256: {result['apkSha256']}.
APK size: {result['apkBytes']} bytes.
Signing certificate SHA-256: {CERT}.
'''
        (output / 'SG-Delivery-B890-Official-Report.md').write_text(report)
    print(json.dumps(result, indent=2))


if __name__ == '__main__':
    command = sys.argv[1]
    if command == 'source':
        print(json.dumps(source(), indent=2))
    elif command == 'restore':
        restore(sys.argv[2])
    elif command == 'verify':
        verify(sys.argv[2], sys.argv[3], sys.argv[4], len(sys.argv) > 5 and sys.argv[5] == 'signed')
    else:
        raise SystemExit('Expected source, restore or verify')
