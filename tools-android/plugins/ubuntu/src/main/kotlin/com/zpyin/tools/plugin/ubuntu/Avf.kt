package com.zpyin.tools.plugin.ubuntu

import android.content.Context
import android.content.pm.PackageManager
import android.os.ParcelFileDescriptor
import android.util.Property
import java.io.File
import java.io.InputStream
import java.lang.reflect.Constructor
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method
import java.lang.reflect.Proxy
import java.util.concurrent.Executor

/** What this device allows, in the order in which the user has to sort it out. */
internal enum class Support { READY, NO_FRAMEWORK, NO_PERMISSION, PROTECTED_ONLY }

internal class VmSpec(
    val kernel: File,
    val params: String,
    /** Attached in this order as /dev/vda, /dev/vdb, ... */
    val disks: List<Pair<File, Boolean>>,
    val memoryBytes: Long,
    val allCpus: Boolean,
)

/**
 * The Android Virtualization Framework (android.system.virtualmachine). Its classes are part of Android but
 * not of the public SDK, so everything goes through reflection. Checked against the source of
 * android-17.0.0_r2; a method that a device lacks fails with its name in the message.
 *
 * All calls block on a system service: never use them on the main thread.
 */
internal object Avf {
    val PERMISSIONS = listOf("android.permission.MANAGE_VIRTUAL_MACHINE", "android.permission.USE_CUSTOM_VIRTUAL_MACHINE")
    private const val FEATURE = "android.software.virtualization_framework"
    private const val PKG = "android.system.virtualmachine."
    private const val NAME = "tools-ubuntu"
    private const val CAPABILITY_NON_PROTECTED = 2

    /**
     * Lists the methods of a framework class, hidden ones included. Asking through a class of the framework
     * itself is what makes the hidden ones visible (the technique of LSPosed's LSPass, Apache License 2.0).
     */
    private val declaredMethods: Property<Class<*>, Array<Method>> by lazy {
        @Suppress("UNCHECKED_CAST")
        Property.of(Class::class.java, Array<Method>::class.java, "DeclaredMethods") as Property<Class<*>, Array<Method>>
    }

    private val declaredConstructors: Property<Class<*>, Array<Constructor<*>>> by lazy {
        @Suppress("UNCHECKED_CAST")
        Property.of(Class::class.java, emptyArray<Constructor<*>>().javaClass, "DeclaredConstructors") as Property<Class<*>, Array<Constructor<*>>>
    }

    private fun create(name: String): Any {
        val type = type(name)
        val constructor = declaredConstructors.get(type).firstOrNull { it.parameterCount == 0 }
            ?: throw NoSuchMethodException("This Android version has no $name()")
        return constructor.apply { isAccessible = true }.newInstance()
    }

    private fun type(name: String): Class<*> = Class.forName(PKG + name)

    private fun find(type: Class<*>, name: String, args: Array<out Any?>): Method {
        var c: Class<*>? = type
        while (c != null && c != Any::class.java) {
            declaredMethods.get(c).firstOrNull { m ->
                m.name == name && m.parameterCount == args.size &&
                    m.parameterTypes.withIndex().all { (i, p) -> accepts(p, args[i]) }
            }?.let { return it.apply { isAccessible = true } }
            c = c.superclass
        }
        throw NoSuchMethodException("This Android version has no ${type.simpleName}.$name")
    }

    private fun accepts(type: Class<*>, value: Any?): Boolean =
        if (value == null) !type.isPrimitive else type.kotlin.javaObjectType.isInstance(value)

    private fun call(target: Any, name: String, vararg args: Any?): Any? = invoke(find(target.javaClass, name, args), target, args)
    private fun callStatic(type: Class<*>, name: String, vararg args: Any?): Any? = invoke(find(type, name, args), null, args)

    private fun invoke(method: Method, target: Any?, args: Array<out Any?>): Any? = try {
        method.invoke(target, *args)
    } catch (e: InvocationTargetException) {
        throw e.targetException
    }

    private fun manager(context: Context): Any =
        checkNotNull(context.applicationContext.getSystemService(type("VirtualMachineManager"))) { "No virtual machine service" }

    fun support(context: Context): Support {
        val packages = context.packageManager
        if (!packages.hasSystemFeature(FEATURE)) return Support.NO_FRAMEWORK
        val missing = PERMISSIONS.any { context.checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        val capabilities = runCatching { call(manager(context), "getCapabilities") as Int }.getOrNull()
        return when {
            capabilities == 0 -> Support.NO_FRAMEWORK
            capabilities != null && capabilities and CAPABILITY_NON_PROTECTED == 0 -> Support.PROTECTED_ONLY
            missing -> Support.NO_PERMISSION
            else -> Support.READY
        }
    }

    /** False only if the manufacturer built the framework without networking. */
    fun hasNetwork(context: Context): Boolean =
        runCatching { call(manager(context), "isFeatureEnabled", "com.android.kvm.NETWORK") as Boolean }.getOrDefault(true)

    /** Creates and starts the machine. [onStopped] gets the framework's reason once, from any thread. */
    fun start(context: Context, spec: VmSpec, onStopped: (String) -> Unit): Vm {
        val image = create("VirtualMachineCustomImageConfig\$Builder")
        call(image, "setKernelPath", spec.kernel.path)
        spec.params.split(' ').forEach { call(image, "addParam", it) }
        val disk = type("VirtualMachineCustomImageConfig\$Disk")
        for ((file, writable) in spec.disks) {
            call(image, "addDisk", callStatic(disk, if (writable) "RWDisk" else "RODisk", file.path))
        }
        call(image, "useNetwork", true)
        call(image, "useAutoMemoryBalloon", false) // corrupts memory on some devices, see KERNEL_PARAMS
        // Never shown. Without a GPU backend Android runs "crosvm_minimal", which may be built without networking.
        runCatching {
            val gpu = create("VirtualMachineCustomImageConfig\$GpuConfig\$Builder")
            call(gpu, "setBackend", "2d")
            call(gpu, "setRendererUseSurfaceless", true)
            call(image, "setGpuConfig", call(gpu, "build"))
        }

        val config = type("VirtualMachineConfig\$Builder").getConstructor(Context::class.java).newInstance(context.applicationContext)
        call(config, "setProtectedVm", false)
        call(config, "setMemoryBytes", spec.memoryBytes)
        call(config, "setCpuTopology", if (spec.allCpus) 1 else 0)
        call(config, "setDebugLevel", 1) // needed to read the boot messages
        call(config, "setVmOutputCaptured", true)
        call(config, "setCustomImageConfig", call(image, "build"))
        val built = call(config, "build")

        // The framework remembers a machine by name with its old settings; the disks are ours and stay.
        val manager = manager(context)
        runCatching { call(manager, "delete", NAME) }
        val vm = checkNotNull(call(manager, "create", NAME, built))
        call(vm, "setCallback", Executor { it.run() }, callback(onStopped))
        call(vm, "run")
        return Vm(vm)
    }

    private fun callback(onStopped: (String) -> Unit): Any {
        val type = type("VirtualMachineCallback")
        return Proxy.newProxyInstance(Avf::class.java.classLoader, arrayOf(type)) { self, method, args ->
            when (method.name) {
                "onStopped" -> onStopped(stopReason(args[1] as Int))
                "onError" -> android.util.Log.w("Ubuntu", "VM error ${args[1]}: ${args[2]}")
                "hashCode" -> return@newProxyInstance System.identityHashCode(self)
                "equals" -> return@newProxyInstance self === args[0]
                "toString" -> return@newProxyInstance "UbuntuVmCallback"
            }
            null
        }
    }

    private fun stopReason(code: Int): String = when (code) {
        -1 -> "VIRTUALIZATION_SERVICE_DIED"
        0 -> "INFRASTRUCTURE_ERROR"
        1 -> "KILLED"
        3 -> SHUTDOWN
        4 -> "START_FAILED"
        5 -> REBOOT
        6 -> "CRASH"
        16 -> "HANGUP"
        else -> "code $code"
    }

    const val SHUTDOWN = "SHUTDOWN"
    const val REBOOT = "REBOOT"

    class Vm(private val vm: Any) {
        /** Must be read all the time: a full pipe would stall the guest. */
        val console: InputStream get() = call(vm, "getConsoleOutput") as InputStream
        val log: InputStream get() = call(vm, "getLogOutput") as InputStream

        fun connect(port: Long): ParcelFileDescriptor = call(vm, "connectVsock", port) as ParcelFileDescriptor

        /** Pulls the plug. */
        fun stop() {
            call(vm, "stop")
        }
    }
}
