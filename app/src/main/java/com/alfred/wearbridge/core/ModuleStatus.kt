package com.alfred.wearbridge.core

/**
 * 模块激活状态。HookEntry 在模块自己的进程里把这两个方法替换掉，
 * 所以 App 内调用能拿到真实结果。不要改成 const / inline。
 */
object ModuleStatus {
    @JvmStatic
    fun isActive(): Boolean = false

    /** Xposed API 版本；未激活时为 0。 */
    @JvmStatic
    fun apiVersion(): Int = 0
}
