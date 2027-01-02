package com.alfred.wearbridge.hook.compat

import com.alfred.wearbridge.core.camera.MediaBridgeContract
import com.alfred.wearbridge.core.compat.ApkFileStat
import com.alfred.wearbridge.core.compat.FeatureCompatibilityEvaluator
import com.alfred.wearbridge.core.compat.HookAvailabilityState
import com.alfred.wearbridge.core.compat.ModifierConstraint
import com.alfred.wearbridge.core.compat.PointResolveStatus
import com.alfred.wearbridge.core.compat.ResolutionStrategy
import com.alfred.wearbridge.core.compat.StaticUnitStatus
import com.alfred.wearbridge.core.compat.StrategyKind
import com.alfred.wearbridge.core.compat.WearBridgeHookCatalog
import com.alfred.wearbridge.core.contract.PackageNames
import com.alfred.wearbridge.data.compat.ApkAccessProvider
import com.alfred.wearbridge.data.compat.ApkScannerEngine
import com.alfred.wearbridge.data.compat.DexClassCandidate
import com.alfred.wearbridge.data.compat.DexFieldCandidate
import com.alfred.wearbridge.data.compat.DexMethodCandidate
import com.alfred.wearbridge.data.compat.DexQueryEngine
import com.alfred.wearbridge.data.compat.DexQuerySession
import com.alfred.wearbridge.data.compat.DexSessionOpenResult
import com.alfred.wearbridge.data.compat.InstalledPackageInput
import com.alfred.wearbridge.data.compat.PreparedApkAccess
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * End-to-end Phase 2 catalog + scanner verification across multi-version R8 and Kotlin-lambda
 * fixtures for all 4 Tier-1 hook families + shared SupportApi guard.
 */
class Phase2MigrationTest {

    private data class MockMethod(
        val owner: String,
        val name: String,
        val descriptor: String,
        val isStatic: Boolean,
        val returnDesc: String,
        val paramCount: Int,
        val paramTypes: List<String> = emptyList(),
        val strings: Set<String> = emptySet(),
        val numbers: Set<Long> = emptySet(),
        val invokes: Set<String> = emptySet(),
        val callers: Set<String> = emptySet(),
        val classFieldCount: Int = 0,
        val classFieldTypes: Set<String> = emptySet(),
        val returnEnumConstants: Set<String> = emptySet(),
    )

    private data class MockClass(
        val owner: String,
        val strings: Set<String> = emptySet(),
        val fieldCount: Int = 0,
        val fieldTypes: Set<String> = emptySet(),
    )

    private class InMemoryDexSession(
        private val classes: List<MockClass> = emptyList(),
        private val methods: List<MockMethod> = emptyList(),
    ) : DexQuerySession {

        override fun findExactClass(owner: String): DexClassCandidate? =
            classes.firstOrNull { it.owner == owner }?.let {
                DexClassCandidate(it.owner, it.fieldCount, it.fieldTypes)
            }

        override fun findExactMethods(
            owner: String,
            name: String,
            descriptor: String,
            isStatic: Boolean?,
        ): List<DexMethodCandidate> = methods.filter {
            it.owner == owner &&
                it.name == name &&
                (descriptor.isEmpty() || it.descriptor == descriptor) &&
                (isStatic == null || it.isStatic == isStatic)
        }.map(::toCand)

        override fun findExactConstructors(owner: String, descriptor: String): List<DexMethodCandidate> =
            methods.filter {
                it.owner == owner && it.name == "<init>" && (descriptor.isEmpty() || it.descriptor == descriptor)
            }.map(::toCand)

        override fun findExactFields(
            owner: String,
            name: String,
            descriptor: String,
            isStatic: Boolean?,
        ): List<DexFieldCandidate> = emptyList()

        override fun findClasses(
            signature: ResolutionStrategy.DexStructuralSignature,
            anchorOwner: String?,
        ): List<DexClassCandidate> = classes.filter { cls ->
            val ownerFilter = anchorOwner ?: signature.ownerClassName
            (ownerFilter == null || cls.owner == ownerFilter) &&
                signature.usingStrings.all { s -> cls.strings.any { it.contains(s) } }
        }.map { DexClassCandidate(it.owner, it.fieldCount, it.fieldTypes) }

        override fun findMethods(
            signature: ResolutionStrategy.DexStructuralSignature,
            anchorOwner: String?,
            isConstructor: Boolean,
        ): List<DexMethodCandidate> = methods.filter { m ->
            val ownerFilter = anchorOwner ?: signature.ownerClassName
            (isConstructor == (m.name == "<init>")) &&
                (ownerFilter == null || m.owner == ownerFilter) &&
                (signature.searchPackages.isEmpty() || signature.searchPackages.any { m.owner.startsWith("$it.") }) &&
                when (signature.modifierConstraint) {
                    ModifierConstraint.STATIC_ONLY -> m.isStatic
                    ModifierConstraint.NON_STATIC_ONLY -> !m.isStatic
                    ModifierConstraint.ANY -> true
                } &&
                (signature.returnTypeSuffix == null || m.returnDesc.endsWith("${signature.returnTypeSuffix};")) &&
                (signature.paramTypes == null || matchesParams(m.paramTypes, signature.paramTypes)) &&
                (signature.methodNameCandidates.isEmpty() || m.name in signature.methodNameCandidates) &&
                signature.usingStrings.all { s -> m.strings.any { it.contains(s) } } &&
                signature.usingNumbers.all { it in m.numbers } &&
                signature.invokedMethods.all { it in m.invokes } &&
                signature.callerMethods.all { it in m.callers } &&
                (signature.minFieldCount <= 0 || m.classFieldCount >= signature.minFieldCount) &&
                signature.fieldTypes.all { req -> req in m.classFieldTypes }
        }.map(::toCand)

        override fun findFields(
            signature: ResolutionStrategy.DexStructuralSignature,
            anchorOwner: String?,
        ): List<DexFieldCandidate> = emptyList()

        override fun close() = Unit

        private fun matchesParams(actual: List<String>, expected: List<String>): Boolean {
            if (actual.size != expected.size) return false
            return expected.indices.all { i -> expected[i] == "?" || expected[i] == actual[i] }
        }

        private fun toCand(m: MockMethod) = DexMethodCandidate(
            owner = m.owner,
            name = m.name,
            descriptor = m.descriptor,
            isStatic = m.isStatic,
            returnTypeDescriptor = m.returnDesc,
            paramCount = m.paramCount,
            declaringClassFieldCount = m.classFieldCount,
            declaringClassFieldTypes = m.classFieldTypes,
            returnTypeEnumConstants = m.returnEnumConstants,
        )
    }

    private fun runScan(
        pkg: String,
        versionName: String,
        versionCode: Long,
        session: DexQuerySession,
    ) = ApkScannerEngine(
        registry = WearBridgeHookCatalog.registry,
        dexQueryEngine = object : DexQueryEngine {
            override fun open(apkPaths: List<String>) = DexSessionOpenResult.Opened(session)
        },
        apkAccessProvider = object : ApkAccessProvider {
            override fun prepare(input: InstalledPackageInput) = PreparedApkAccess.Ready(
                scanApkPaths = input.allApkPaths,
                originalStats = listOf(ApkFileStat(input.sourceDir, 1024L, 1_760_000_000L)),
            )
        },
        moduleVersionCode = 11,
        androidSdkInt = 36,
    ).scanPackage(
        InstalledPackageInput(
            packageName = pkg,
            longVersionCode = versionCode,
            versionName = versionName,
            lastUpdateTime = 1_760_000_000_000L,
            sourceDir = "/data/app/$pkg/base.apk",
        ),
        generation = 1L,
    )

    @Test
    fun cameraController_resolvesRenumberedLambdasViaDexSignature_andDisablesWhenSafetyGuardMissing() {
        val supportApi = "com.samsung.android.companionapps.cameracontroller.event.SupportApi"
        val sender = "com.samsung.android.companionapps.cameracontroller.interfaceconnection.CamCtrlEnableSender"
        val sc = "com.samsung.android.companionapps.cameracontroller.datalayer.ServiceConnection"

        val cameraMethods = listOf(
            MockMethod(supportApi, "initialize", "()V", false, "V", 0),
            MockMethod(supportApi, "isSupportWatch", "()Z", false, "Z", 0),
            MockMethod(supportApi, "getOneUiVersion", "()I", false, "I", 0),
            MockMethod(supportApi, "isSamsungDevice", "()Z", false, "Z", 0),
            MockMethod(sender, "sendMessage", "(Landroid/content/Context;)V", false, "V", 1),
            // Kotlin renumbered lambdas from $0/$1 to $7/$9 — DexKit structural signature resolves both!
            MockMethod(
                owner = sender,
                name = "sendMessage\$lambda\$7",
                descriptor = "(Landroid/content/Context;Lcom/google/android/gms/tasks/Task;)V",
                isStatic = true,
                returnDesc = "V",
                paramCount = 2,
                paramTypes = listOf("android.content.Context", "com.google.android.gms.tasks.Task"),
                strings = setOf(MediaBridgeContract.PATH_CAMERA_CONTROLLER_OOBE, MediaBridgeContract.OOBE_APP_DISABLE),
            ),
            MockMethod(
                owner = sender,
                name = "sendMessage\$lambda\$9",
                descriptor = "(Landroid/content/Context;Lcom/google/android/gms/tasks/Task;)V",
                isStatic = true,
                returnDesc = "V",
                paramCount = 2,
                paramTypes = listOf("android.content.Context", "com.google.android.gms.tasks.Task"),
                strings = setOf(MediaBridgeContract.PATH_CAMERA_CONTROLLER_OOBE),
                invokes = setOf("$supportApi#getOneUiVersion"),
            ),
            MockMethod(sc, "parseReceivedMessageFromConsumer", "(Ljava/lang/String;Ljava/lang/String;)V", false, "V", 2),
        )

        val okManifest = runScan(PackageNames.PLUGIN, "2.2.15", 202150000L, InMemoryDexSession(methods = cameraMethods))
        val camUnit = okManifest.units.getValue(WearBridgeHookCatalog.UNIT_PLUGIN_CAMERA_CONTROLLER)
        // Missing optional companion_initialize/service_conn_init/node_manager_ctor yields DEGRADED, core works!
        assertEquals(StaticUnitStatus.DEGRADED, camUnit.status)
        assertEquals(
            "sendMessage\$lambda\$7",
            camUnit.points.getValue("sender_lambda_disable").members.single().name,
        )
        assertEquals(
            StrategyKind.DEX_SIGNATURE,
            camUnit.points.getValue("sender_lambda_disable").strategyUsed,
        )
        assertEquals(
            "sendMessage\$lambda\$9",
            camUnit.points.getValue("sender_lambda_enable").members.single().name,
        )

        // When SupportApi.initialize SAFETY_GUARD is missing, BOTH guard and dependent camera unit auto-disable!
        val missingGuardManifest = runScan(
            PackageNames.PLUGIN,
            "2.3.0",
            203000000L,
            InMemoryDexSession(methods = cameraMethods.filterNot { it.name == "initialize" }),
        )
        assertEquals(
            StaticUnitStatus.INCOMPATIBLE_STATIC,
            missingGuardManifest.units.getValue(WearBridgeHookCatalog.UNIT_PLUGIN_GUARD_SUPPORT_API).status,
        )
        val disabledCam = missingGuardManifest.units.getValue(WearBridgeHookCatalog.UNIT_PLUGIN_CAMERA_CONTROLLER)
        assertEquals(StaticUnitStatus.INCOMPATIBLE_STATIC, disabledCam.status)
        assertTrue(disabledCam.summaryReason!!.contains("DEPENDENCY_UNAVAILABLE"))

        // Future plugin build renames ServiceConnection.parseReceivedMessageFromConsumer -> DexKit signature resolves it!
        val renamedParseMethods = cameraMethods.map { m ->
            if (m.name == "parseReceivedMessageFromConsumer") {
                m.copy(
                    name = "handleConsumerMessage",
                    paramTypes = listOf("java.lang.String", "java.lang.String"),
                    strings = setOf(
                        MediaBridgeContract.CMD_REQUEST_CAMERA_START,
                        MediaBridgeContract.CMD_NOTIFY_APP_LAUNCHED,
                    ),
                )
            } else {
                m
            }
        }
        val renamedManifest = runScan(PackageNames.PLUGIN, "2.3.1", 203010000L, InMemoryDexSession(methods = renamedParseMethods))
        val renamedCamUnit = renamedManifest.units.getValue(WearBridgeHookCatalog.UNIT_PLUGIN_CAMERA_CONTROLLER)
        assertEquals(StaticUnitStatus.DEGRADED, renamedCamUnit.status)
        assertEquals(
            "handleConsumerMessage",
            renamedCamUnit.points.getValue("service_conn_parse_msg").members.single().name,
        )
        assertEquals(
            StrategyKind.DEX_SIGNATURE,
            renamedCamUnit.points.getValue("service_conn_parse_msg").strategyUsed,
        )
    }

    @Test
    fun shealthRegion_handles710Profile_714DegradedHealthConnect_andFuture720DexSignature() {
        val listener = "com.samsung.android.app.shealth.wearable.service.WearOsListenerService"
        val flavorUtil = "com.samsung.android.sdk.healthdata.privileged.util.FlavorUtil"
        val cscRepo = "com.samsung.android.rubin.sdk.common.condition.CscChinaRepository"

        val commonMethods = listOf(
            MockMethod(
                owner = listener,
                name = "closeChannel",
                descriptor = "(Ljava/io/InputStream;Lcom/google/android/gms/wearable/ChannelClient\$Channel;Lnmd;)V",
                isStatic = false,
                returnDesc = "V",
                paramCount = 3,
                paramTypes = listOf("java.io.InputStream", "com.google.android.gms.wearable.ChannelClient\$Channel", "nmd"),
            ),
            MockMethod(flavorUtil, "isChinaApk", "()Z", true, "Z", 0),
            MockMethod(cscRepo, "isChinaDevice", "()Z", false, "Z", 0),
        )

        // 1. Verified 7.1.0.038: Tier 2 resolves wun.t0, s080.n0, and cfe.
        val m710 = runScan(
            PackageNames.SHEALTH,
            "7.1.0.038",
            7010038L,
            InMemoryDexSession(
                classes = listOf(MockClass("cfe")),
                methods = commonMethods + listOf(
                    MockMethod("wun", "t0", "(Landroid/content/Context;)Z", true, "Z", 1),
                    MockMethod("s080", "n0", "()Z", true, "Z", 0),
                ),
            ),
        )
        assertEquals(StaticUnitStatus.AVAILABLE, m710.units.getValue(WearBridgeHookCatalog.UNIT_SHEALTH_CHINA_ACCOUNT).status)
        assertEquals(StaticUnitStatus.AVAILABLE, m710.units.getValue(WearBridgeHookCatalog.UNIT_SHEALTH_HEALTH_CONNECT).status)

        // 2a. Verified 7.1.4.003 with real oxp.G/ode/qh7 + distractor j6h.e -> all units AVAILABLE!
        val hcReceiver = "com.samsung.android.app.shealth.hsp.DataChangeReceiver"
        val m714Full = runScan(
            PackageNames.SHEALTH,
            "7.1.4.003",
            7014003L,
            InMemoryDexSession(
                classes = listOf(MockClass("ode"), MockClass("qh7", strings = setOf("Hsp-DataSyncManager"))),
                methods = commonMethods + listOf(
                    MockMethod("l6i", "z", "(Landroid/content/Context;)Z", true, "Z", 1),
                    MockMethod("oxp", "G", "()Z", true, "Z", 0, strings = setOf("prodFinal", "china"), callers = setOf(hcReceiver)),
                    MockMethod("j6h", "e", "()Z", true, "Z", 0, callers = setOf(hcReceiver)),
                ),
            ),
        )
        assertEquals(StaticUnitStatus.AVAILABLE, m714Full.units.getValue(WearBridgeHookCatalog.UNIT_SHEALTH_CHINA_ACCOUNT).status)
        assertEquals(StaticUnitStatus.AVAILABLE, m714Full.units.getValue(WearBridgeHookCatalog.UNIT_SHEALTH_FLAVOR_UTIL).status)
        assertEquals(StaticUnitStatus.AVAILABLE, m714Full.units.getValue(WearBridgeHookCatalog.UNIT_SHEALTH_CSC_REPO).status)
        assertEquals(StaticUnitStatus.AVAILABLE, m714Full.units.getValue(WearBridgeHookCatalog.UNIT_SHEALTH_HEALTH_CONNECT).status)
        assertEquals(
            "oxp",
            m714Full.units.getValue(WearBridgeHookCatalog.UNIT_SHEALTH_HEALTH_CONNECT)
                .points.getValue("base_flavor_gate").members.single().owner,
        )
        assertEquals(
            setOf("ode", "qh7"),
            m714Full.units.getValue(WearBridgeHookCatalog.UNIT_SHEALTH_HEALTH_CONNECT)
                .points.getValue("health_connect_caller").members.map { it.owner }.toSet(),
        )

        // 2b. When health_connect gate is absent on a build, it degrades independently without breaking core/advanced!
        val m714 = runScan(
            PackageNames.SHEALTH,
            "7.1.4.003",
            7014003L,
            InMemoryDexSession(
                methods = commonMethods + listOf(
                    MockMethod("l6i", "z", "(Landroid/content/Context;)Z", true, "Z", 1),
                ),
            ),
        )
        assertEquals(StaticUnitStatus.AVAILABLE, m714.units.getValue(WearBridgeHookCatalog.UNIT_SHEALTH_CHINA_ACCOUNT).status)
        assertEquals(StaticUnitStatus.AVAILABLE, m714.units.getValue(WearBridgeHookCatalog.UNIT_SHEALTH_FLAVOR_UTIL).status)
        assertEquals(StaticUnitStatus.AVAILABLE, m714.units.getValue(WearBridgeHookCatalog.UNIT_SHEALTH_CSC_REPO).status)
        assertEquals(StaticUnitStatus.INCOMPATIBLE_STATIC, m714.units.getValue(WearBridgeHookCatalog.UNIT_SHEALTH_HEALTH_CONNECT).status)

        val advFeature = FeatureCompatibilityEvaluator.evaluate(
            feature = WearBridgeHookCatalog.registry.featureById(WearBridgeHookCatalog.FEATURE_SHEALTH_ADVANCED_UNLOCK)!!,
            installedPackages = setOf(PackageNames.SHEALTH),
            unitStates = mapOf(
                (PackageNames.SHEALTH to WearBridgeHookCatalog.UNIT_SHEALTH_FLAVOR_UTIL) to HookAvailabilityState.AVAILABLE,
                (PackageNames.SHEALTH to WearBridgeHookCatalog.UNIT_SHEALTH_CSC_REPO) to HookAvailabilityState.AVAILABLE,
                (PackageNames.SHEALTH to WearBridgeHookCatalog.UNIT_SHEALTH_HEALTH_CONNECT) to HookAvailabilityState.INCOMPATIBLE_STATIC,
            ),
        )
        assertEquals(HookAvailabilityState.DEGRADED, advFeature.state)

        // 3. Hypothetical 7.2.0.001 R8 rename -> Tier 3 DexKit resolves xyz.k and disambiguates base_flavor_gate cleanly!
        val m720 = runScan(
            PackageNames.SHEALTH,
            "7.2.0.001",
            7020001L,
            InMemoryDexSession(
                classes = listOf(MockClass("hsp72", strings = setOf("Hsp-DataSyncManager"))),
                methods = commonMethods + listOf(
                    MockMethod(
                        owner = "xyz",
                        name = "k",
                        descriptor = "(Landroid/content/Context;)Z",
                        isStatic = true,
                        returnDesc = "Z",
                        paramCount = 1,
                        paramTypes = listOf("android.content.Context"),
                        strings = setOf("CN", "mcc"),
                    ),
                    MockMethod(
                        owner = "flv72",
                        name = "a",
                        descriptor = "()Z",
                        isStatic = true,
                        returnDesc = "Z",
                        paramCount = 0,
                        strings = setOf("china"),
                        callers = setOf(hcReceiver),
                    ),
                    MockMethod(
                        owner = "other72",
                        name = "e",
                        descriptor = "()Z",
                        isStatic = true,
                        returnDesc = "Z",
                        paramCount = 0,
                        callers = setOf(hcReceiver),
                    ),
                ),
            ),
        )
        val china720 = m720.units.getValue(WearBridgeHookCatalog.UNIT_SHEALTH_CHINA_ACCOUNT)
        assertEquals(StaticUnitStatus.AVAILABLE, china720.status)
        assertEquals("xyz", china720.points.getValue("china_account_predicate").members.single().owner)
        assertEquals(StrategyKind.DEX_SIGNATURE, china720.points.getValue("china_account_predicate").strategyUsed)
        val hc720 = m720.units.getValue(WearBridgeHookCatalog.UNIT_SHEALTH_HEALTH_CONNECT)
        assertEquals(StaticUnitStatus.AVAILABLE, hc720.status)
        assertEquals("flv72", hc720.points.getValue("base_flavor_gate").members.single().owner)
        assertEquals(listOf("hsp72"), hc720.points.getValue("health_connect_caller").members.map { it.owner })
    }

    @Test
    fun shmRegion_missingOptionalLegacyEcgTncStaysAvailable_andResolvesRenamed160() {
        val shmPkg = PackageNames.SHM
        val utilClass = "$shmPkg.util.z"
        val classes = listOf(
            MockClass("$shmPkg.home.ui.activity.SHealthMonitorMainActivity"),
            MockClass("$shmPkg.bp.ui.activity.SHealthMonitorDeepLinkActivity"),
        )
        val methods = listOf(
            MockMethod(
                owner = utilClass,
                name = "m0",
                descriptor = "()L$shmPkg/util/SupportedType;",
                isStatic = true,
                returnDesc = "L$shmPkg/util/SupportedType;",
                paramCount = 0,
                paramTypes = emptyList(),
                returnEnumConstants = setOf("ALL_SUPPORT", "NOT_SUPPORT"),
            ),
            MockMethod(
                owner = utilClass,
                name = "getSavedSimNetworkCountry",
                descriptor = "()Ljava/lang/String;",
                isStatic = true,
                returnDesc = "Ljava/lang/String;",
                paramCount = 0,
                paramTypes = emptyList(),
            ),
            MockMethod(
                owner = utilClass,
                name = "getNetworkCountryIso",
                descriptor = "(Landroid/content/Context;)Ljava/lang/String;",
                isStatic = true,
                returnDesc = "Ljava/lang/String;",
                paramCount = 1,
                paramTypes = listOf("android.content.Context"),
            ),
            MockMethod(
                owner = utilClass,
                name = "getCscCountryIso",
                descriptor = "()Ljava/lang/String;",
                isStatic = true,
                returnDesc = "Ljava/lang/String;",
                paramCount = 0,
                paramTypes = emptyList(),
            ),
            MockMethod(
                owner = utilClass,
                name = "cancelNotification",
                descriptor = "(Landroid/content/Context;)V",
                isStatic = true,
                returnDesc = "V",
                paramCount = 1,
                paramTypes = listOf("android.content.Context"),
            ),
            MockMethod(
                owner = utilClass,
                name = "p9",
                descriptor = "(I)Z",
                isStatic = true,
                returnDesc = "Z",
                paramCount = 1,
                paramTypes = listOf("int"),
            ),
            MockMethod(
                owner = "aa.b",
                name = "q",
                descriptor = "(Landroid/content/Context;)Ljava/util/Map;",
                isStatic = true,
                returnDesc = "Ljava/util/Map;",
                paramCount = 1,
                paramTypes = listOf("android.content.Context"),
                strings = setOf("countryCd"),
            ),
            MockMethod(
                owner = "zz.cm",
                name = "dispatch",
                descriptor = "(Lcom/samsung/android/shealthmonitor/util/CommonConstants\$ACTION_TYPE;Ljava/lang/Object;)V",
                isStatic = false,
                returnDesc = "V",
                paramCount = 2,
                paramTypes = listOf(
                    "$shmPkg.util.CommonConstants\$ACTION_TYPE",
                    "java.lang.Object",
                ),
                callers = setOf("$shmPkg.ui.activity.MainActivity#onCreate"),
            ),
            MockMethod("com.samsung.android.sdk.SsdkVendorCheck", "isSamsungDevice", "()Z", true, "Z", 0),
            MockMethod("$shmPkg.ui.activity.MainActivity", "onCreate", "(Landroid/os/Bundle;)V", false, "V", 1),
            MockMethod(
                owner = "zz.r",
                name = "check",
                descriptor = "()Z",
                isStatic = false,
                returnDesc = "Z",
                paramCount = 0,
                paramTypes = emptyList(),
                classFieldCount = 5,
                classFieldTypes = setOf("Ljava/lang/Object;"),
                strings = setOf("AES/GCM/NoPadding", "test-keys", "/system/xbin/which"),
            ),
            MockMethod(
                owner = "qq.w",
                name = "f",
                descriptor = "()Z",
                isStatic = false,
                returnDesc = "Z",
                paramCount = 0,
                paramTypes = emptyList(),
                strings = setOf("ecg_onboarding"),
            ),
            MockMethod(
                owner = "rr.s",
                name = "g",
                descriptor = "()V",
                isStatic = true,
                returnDesc = "V",
                paramCount = 0,
                paramTypes = emptyList(),
                strings = setOf("syncAll"),
            ),
        )

        // Note: legacy d8.b.d (ecg_tnc, OPTIONAL_LEGACY) is absent in 1.6.0 — core STILL stays AVAILABLE!
        val manifest = runScan(shmPkg, "1.6.0.001", 1600001L, InMemoryDexSession(classes, methods))
        val core = manifest.units.getValue(WearBridgeHookCatalog.UNIT_SHM_CORE)
        assertEquals(StaticUnitStatus.AVAILABLE, core.status)
        assertEquals(PointResolveStatus.MISSING_OPTIONAL, core.points.getValue("ecg_tnc").status)
        assertEquals("zz.r", core.points.getValue("root_check").members.single().owner)
        assertEquals("zz.cm", core.points.getValue("control_manager_action").members.single().owner)

        val ageGate = manifest.units.getValue(WearBridgeHookCatalog.UNIT_SHM_AGE_GATE)
        assertEquals(StaticUnitStatus.AVAILABLE, ageGate.status)
        assertEquals("p9", ageGate.points.getValue("age_gate_method").members.single().name)

        val syncRetry = manifest.units.getValue(WearBridgeHookCatalog.UNIT_SHM_SYNC_RETRY)
        assertEquals(StaticUnitStatus.AVAILABLE, syncRetry.status)
        assertEquals("rr.s", syncRetry.points.getValue("sync_all").members.single().owner)
    }

    @Test
    fun shmRegion_resolves154And152WithoutSingleLetterCollisions() {
        val shmPkg = PackageNames.SHM
        val utilO = "$shmPkg.util.o"
        val classes = listOf(
            MockClass("$shmPkg.home.ui.activity.SHealthMonitorMainActivity"),
            MockClass("$shmPkg.bp.ui.activity.SHealthMonitorDeepLinkActivity"),
        )

        // SHM 1.5.4.004 layout including real decoy util.o.o() region-group method and shifted symbols.
        val methods154 = listOf(
            MockMethod(
                owner = utilO,
                name = "J",
                descriptor = "()Lcom/samsung/android/shealthmonitor/util/CommonConstants\$SupportedType;",
                isStatic = true,
                returnDesc = "Lcom/samsung/android/shealthmonitor/util/CommonConstants\$SupportedType;",
                paramCount = 0,
                paramTypes = emptyList(),
                returnEnumConstants = setOf("ALL_SUPPORT", "ALL_NOT_SUPPORT"),
            ),
            MockMethod(
                owner = utilO,
                name = "E",
                descriptor = "()Ljava/lang/String;",
                isStatic = true,
                returnDesc = "Ljava/lang/String;",
                paramCount = 0,
                paramTypes = emptyList(),
                strings = setOf("shealth_monitor_base_app_setup_saved_sim_country"),
            ),
            MockMethod(
                owner = utilO,
                name = "B",
                descriptor = "(Landroid/content/Context;)Ljava/lang/String;",
                isStatic = true,
                returnDesc = "Ljava/lang/String;",
                paramCount = 1,
                paramTypes = listOf("android.content.Context"),
                invokes = setOf("android.telephony.TelephonyManager#getNetworkCountryIso"),
            ),
            // Decoy o() in 1.5.4 (region-group mapper with same ()Ljava/lang/String; descriptor as 1.5.2 CSC!)
            MockMethod(
                owner = utilO,
                name = "o",
                descriptor = "()Ljava/lang/String;",
                isStatic = true,
                returnDesc = "Ljava/lang/String;",
                paramCount = 0,
                paramTypes = emptyList(),
                strings = setOf("EU", "SGE", "SELA"),
            ),
            MockMethod(
                owner = utilO,
                name = "p",
                descriptor = "()Ljava/lang/String;",
                isStatic = true,
                returnDesc = "Ljava/lang/String;",
                paramCount = 0,
                paramTypes = emptyList(),
                strings = setOf("android.os.SemSystemProperties", "ro.csc.countryiso_code"),
            ),
            MockMethod(
                owner = utilO,
                name = "n0",
                descriptor = "(Landroid/content/Context;)V",
                isStatic = true,
                returnDesc = "V",
                paramCount = 1,
                paramTypes = listOf("android.content.Context"),
            ),
            MockMethod(
                owner = utilO,
                name = "c0",
                descriptor = "(I)Z",
                isStatic = true,
                returnDesc = "Z",
                paramCount = 1,
                paramTypes = listOf("int"),
                invokes = setOf("$shmPkg.data.DateOfBirth#isPastThanOrEqual"),
            ),
            MockMethod(
                owner = "io.reactivex.internal.operators.observable.b",
                name = "k",
                descriptor = "(Landroid/content/Context;)Ljava/util/Map;",
                isStatic = true,
                returnDesc = "Ljava/util/Map;",
                paramCount = 1,
                paramTypes = listOf("android.content.Context"),
                strings = setOf("countryCd", "lang"),
            ),
            MockMethod(
                owner = "ra.b",
                name = "g",
                descriptor = "(Lcom/samsung/android/shealthmonitor/util/CommonConstants\$ACTION_TYPE;Ljava/lang/Object;)V",
                isStatic = false,
                returnDesc = "V",
                paramCount = 2,
                paramTypes = listOf("$shmPkg.util.CommonConstants\$ACTION_TYPE", "java.lang.Object"),
                callers = setOf("$shmPkg.ui.activity.MainActivity#onCreate"),
            ),
            MockMethod("com.samsung.android.sdk.SsdkVendorCheck", "isSamsungDevice", "()Z", true, "Z", 0),
            MockMethod("$shmPkg.ui.activity.MainActivity", "onCreate", "(Landroid/os/Bundle;)V", false, "V", 1),
            MockMethod(
                owner = "ol.a",
                name = "k",
                descriptor = "()Z",
                isStatic = false,
                returnDesc = "Z",
                paramCount = 0,
                paramTypes = emptyList(),
                strings = setOf("AES/GCM/NoPadding", "test-keys", "/system/xbin/which"),
            ),
            MockMethod(
                owner = "gb.f",
                name = "e",
                descriptor = "()Z",
                isStatic = true,
                returnDesc = "Z",
                paramCount = 0,
                paramTypes = emptyList(),
                strings = setOf("shealth_monitor_ecg_on_boarding_complete"),
            ),
            MockMethod(
                owner = "ud.a",
                name = "c",
                descriptor = "()Z",
                isStatic = true,
                returnDesc = "Z",
                paramCount = 0,
                paramTypes = emptyList(),
                strings = setOf("S HealthMonitor - HomeWearableHelper", "syncAll()"),
            ),
        )

        val m154 = runScan(shmPkg, "1.5.4.004", 1504004L, InMemoryDexSession(classes, methods154))
        val core154 = m154.units.getValue(WearBridgeHookCatalog.UNIT_SHM_CORE)
        assertEquals(StaticUnitStatus.AVAILABLE, core154.status)
        assertEquals("J", core154.points.getValue("supported_type_method").members.single().name)
        assertEquals("E", core154.points.getValue("saved_country").members.single().name)
        assertEquals("B", core154.points.getValue("direct_sim_country").members.single().name)
        assertEquals("p", core154.points.getValue("direct_csc_country").members.single().name)
        assertEquals("n0", core154.points.getValue("cancel_notification").members.single().name)
        assertEquals(
            "io.reactivex.internal.operators.observable.b",
            core154.points.getValue("contact_us_map").members.single().owner,
        )
        assertEquals("ra.b", core154.points.getValue("control_manager_action").members.single().owner)
        assertEquals("ol.a", core154.points.getValue("root_check").members.single().owner)
        assertEquals("gb.f", core154.points.getValue("ecg_onboarding").members.single().owner)
        assertEquals(
            "c0",
            m154.units.getValue(WearBridgeHookCatalog.UNIT_SHM_AGE_GATE)
                .points.getValue("age_gate_method").members.single().name,
        )
        assertEquals(
            "ud.a",
            m154.units.getValue(WearBridgeHookCatalog.UNIT_SHM_SYNC_RETRY)
                .points.getValue("sync_all").members.single().owner,
        )

        // SHM 1.5.2.002 layout must continue resolving identically without regression.
        val methods152 = listOf(
            MockMethod(
                owner = utilO,
                name = "I",
                descriptor = "()Lcom/samsung/android/shealthmonitor/util/CommonConstants\$SupportedType;",
                isStatic = true,
                returnDesc = "Lcom/samsung/android/shealthmonitor/util/CommonConstants\$SupportedType;",
                paramCount = 0,
                paramTypes = emptyList(),
                returnEnumConstants = setOf("ALL_SUPPORT", "ALL_NOT_SUPPORT"),
            ),
            MockMethod(
                owner = utilO,
                name = "D",
                descriptor = "()Ljava/lang/String;",
                isStatic = true,
                returnDesc = "Ljava/lang/String;",
                paramCount = 0,
                paramTypes = emptyList(),
                strings = setOf("shealth_monitor_base_app_setup_saved_sim_country"),
            ),
            MockMethod(
                owner = utilO,
                name = "A",
                descriptor = "(Landroid/content/Context;)Ljava/lang/String;",
                isStatic = true,
                returnDesc = "Ljava/lang/String;",
                paramCount = 1,
                paramTypes = listOf("android.content.Context"),
                invokes = setOf("android.telephony.TelephonyManager#getNetworkCountryIso"),
            ),
            MockMethod(
                owner = utilO,
                name = "o",
                descriptor = "()Ljava/lang/String;",
                isStatic = true,
                returnDesc = "Ljava/lang/String;",
                paramCount = 0,
                paramTypes = emptyList(),
                strings = setOf("ro.csc.countryiso_code"),
            ),
            MockMethod(
                owner = utilO,
                name = "h0",
                descriptor = "(Landroid/content/Context;)V",
                isStatic = true,
                returnDesc = "V",
                paramCount = 1,
                paramTypes = listOf("android.content.Context"),
            ),
            MockMethod(
                owner = utilO,
                name = "X",
                descriptor = "(I)Z",
                isStatic = true,
                returnDesc = "Z",
                paramCount = 1,
                paramTypes = listOf("int"),
                invokes = setOf("$shmPkg.data.DateOfBirth#isPastThanOrEqual"),
            ),
            MockMethod(
                owner = "s7.e",
                name = "C",
                descriptor = "(Landroid/content/Context;)Ljava/util/Map;",
                isStatic = true,
                returnDesc = "Ljava/util/Map;",
                paramCount = 1,
                paramTypes = listOf("android.content.Context"),
                strings = setOf("countryCd"),
            ),
            MockMethod(
                owner = "qa.b",
                name = "t0",
                descriptor = "(Lcom/samsung/android/shealthmonitor/util/CommonConstants\$ACTION_TYPE;Ljava/lang/Object;)V",
                isStatic = false,
                returnDesc = "V",
                paramCount = 2,
                paramTypes = listOf("$shmPkg.util.CommonConstants\$ACTION_TYPE", "java.lang.Object"),
                callers = setOf("$shmPkg.ui.activity.MainActivity#onCreate"),
            ),
            MockMethod("com.samsung.android.sdk.SsdkVendorCheck", "isSamsungDevice", "()Z", true, "Z", 0),
            MockMethod("$shmPkg.ui.activity.MainActivity", "onCreate", "(Landroid/os/Bundle;)V", false, "V", 1),
            MockMethod(
                owner = "ll.a",
                name = "j",
                descriptor = "()Z",
                isStatic = false,
                returnDesc = "Z",
                paramCount = 0,
                paramTypes = emptyList(),
                strings = setOf("AES/GCM/NoPadding", "test-keys", "/system/xbin/which"),
            ),
            MockMethod(
                owner = "fb.f",
                name = "e",
                descriptor = "()Z",
                isStatic = true,
                returnDesc = "Z",
                paramCount = 0,
                paramTypes = emptyList(),
                strings = setOf("shealth_monitor_ecg_on_boarding_complete"),
            ),
            MockMethod(
                owner = "td.a",
                name = "c",
                descriptor = "()Z",
                isStatic = true,
                returnDesc = "Z",
                paramCount = 0,
                paramTypes = emptyList(),
                strings = setOf("S HealthMonitor - HomeWearableHelper", "syncAll()"),
            ),
        )

        val m152 = runScan(shmPkg, "1.5.2.002", 1502002L, InMemoryDexSession(classes, methods152))
        val core152 = m152.units.getValue(WearBridgeHookCatalog.UNIT_SHM_CORE)
        assertEquals(StaticUnitStatus.AVAILABLE, core152.status)
        assertEquals("D", core152.points.getValue("saved_country").members.single().name)
        assertEquals("A", core152.points.getValue("direct_sim_country").members.single().name)
        assertEquals("o", core152.points.getValue("direct_csc_country").members.single().name)
        assertEquals("h0", core152.points.getValue("cancel_notification").members.single().name)
        assertEquals("s7.e", core152.points.getValue("contact_us_map").members.single().owner)
        assertEquals("qa.b", core152.points.getValue("control_manager_action").members.single().owner)
        assertEquals("ll.a", core152.points.getValue("root_check").members.single().owner)
        assertEquals("fb.f", core152.points.getValue("ecg_onboarding").members.single().owner)
        assertEquals(
            "X",
            m152.units.getValue(WearBridgeHookCatalog.UNIT_SHM_AGE_GATE)
                .points.getValue("age_gate_method").members.single().name,
        )
        assertEquals(
            "td.a",
            m152.units.getValue(WearBridgeHookCatalog.UNIT_SHM_SYNC_RETRY)
                .points.getValue("sync_all").members.single().owner,
        )
    }

    @Test
    fun spayGear_separates5xAnd8x_disablingAccountFixOn8xWhileKeepingDeviceUnlockAvailable() {
        val spayCommon = "com.samsung.android.samsungpay.gear.common.SpayCommonUtils"
        val spayValidity = "com.samsung.android.sdk.samsungpay.v2.SpayValidity"
        val saManager = "com.samsung.android.samsungpay.gear.common.samsungaccount.SamsungAccountManager"
        val nonSec = "com.samsung.android.samsungpay.gear.common.samsungaccount.SamsungAccountManagerNonSec"

        // 8.0.10: SpayCommonUtils.s() resolves, but 5.x SamsungAccountManagerNonSec.j/c/b and SamsungAccountManager.n do not exist.
        val m8x = runScan(
            PackageNames.SPAY_GEAR,
            "8.0.10",
            800100000L,
            InMemoryDexSession(
                methods = listOf(
                    MockMethod(spayCommon, "s", "()Z", true, "Z", 0, strings = setOf("samsung")),
                    MockMethod(spayValidity, "isSamsungDevice", "()Z", true, "Z", 0),
                ),
            ),
        )
        assertEquals(StaticUnitStatus.AVAILABLE, m8x.units.getValue(WearBridgeHookCatalog.UNIT_SPAY_DEVICE_UNLOCK).status)
        assertEquals(
            "s",
            m8x.units.getValue(WearBridgeHookCatalog.UNIT_SPAY_DEVICE_UNLOCK)
                .points.getValue("spay_common_is_samsung").members.single().name,
        )
        assertEquals(StaticUnitStatus.INCOMPATIBLE_STATIC, m8x.units.getValue(WearBridgeHookCatalog.UNIT_SPAY_ACCOUNT_FIX).status)

        // 5.1.48: SpayCommonUtils.u(), SamsungAccountManagerNonSec.j/c/b/o, and inherited SamsungAccountManager.n all resolve.
        val m5x = runScan(
            PackageNames.SPAY_GEAR,
            "5.1.48.25106",
            514825106L,
            InMemoryDexSession(
                methods = listOf(
                    MockMethod(spayCommon, "u", "()Z", true, "Z", 0, strings = setOf("samsung")),
                    MockMethod(spayValidity, "isSamsungDevice", "()Z", true, "Z", 0),
                    MockMethod(nonSec, "j", "()V", false, "V", 0, strings = setOf("requestSAAccessToken")),
                    MockMethod(nonSec, "c", "()Z", false, "Z", 0),
                    MockMethod(nonSec, "b", "()Ljava/lang/String;", false, "Ljava/lang/String;", 0, strings = setOf("samsung_account_email")),
                    MockMethod(nonSec, "o", "()V", false, "V", 0),
                    MockMethod(saManager, "n", "(IILandroid/os/Bundle;)V", false, "V", 3, paramTypes = listOf("int", "int", "android.os.Bundle")),
                ),
            ),
        )
        assertEquals(StaticUnitStatus.AVAILABLE, m5x.units.getValue(WearBridgeHookCatalog.UNIT_SPAY_DEVICE_UNLOCK).status)
        // Optional sa_select_region/country_iso/pref absent in minimal mock -> DEGRADED (core j/c/b/n resolved).
        assertEquals(StaticUnitStatus.DEGRADED, m5x.units.getValue(WearBridgeHookCatalog.UNIT_SPAY_ACCOUNT_FIX).status)
        assertEquals(
            saManager,
            m5x.units.getValue(WearBridgeHookCatalog.UNIT_SPAY_ACCOUNT_FIX)
                .points.getValue("sa_non_sec_notify").members.single().owner,
        )

        // Absent SPAY_GEAR never taints wearable_device_unlock for installed watch plugin!
        val wearableFeature = FeatureCompatibilityEvaluator.evaluate(
            feature = WearBridgeHookCatalog.registry.featureById(WearBridgeHookCatalog.FEATURE_WEARABLE_DEVICE_UNLOCK)!!,
            installedPackages = setOf(PackageNames.PLUGIN),
            unitStates = mapOf(
                (PackageNames.PLUGIN to WearBridgeHookCatalog.UNIT_PLUGIN_GUARD_SUPPORT_API) to HookAvailabilityState.AVAILABLE,
            ),
        )
        assertEquals(HookAvailabilityState.AVAILABLE, wearableFeature.state)
    }
}
