package com.cooler.overclock.ui.components

import org.junit.Assert.assertEquals
import org.junit.Test

class GlassToastTest {

    @Test
    fun `success messages map to SUCCESS`() {
        assertEquals(ToastTone.SUCCESS, classifyToastTone("散热器已连接"))
        assertEquals(ToastTone.SUCCESS, classifyToastTone("已切换到演示模式：飞智 B9X · 30W"))
        assertEquals(ToastTone.SUCCESS, classifyToastTone("发现新版本 v1.1.0"))
        assertEquals(ToastTone.SUCCESS, classifyToastTone("已是最新版本 v1.0.2"))
        assertEquals(ToastTone.SUCCESS, classifyToastTone("设置已保存"))
        assertEquals(ToastTone.SUCCESS, classifyToastTone("灯效已应用"))
    }

    @Test
    fun `warning messages map to WARNING`() {
        assertEquals(ToastTone.WARNING, classifyToastTone("连接已断开"))
        assertEquals(ToastTone.WARNING, classifyToastTone("连接超时，请确认散热器已开机并靠近手机"))
        assertEquals(ToastTone.WARNING, classifyToastTone("请先连接散热器"))
        assertEquals(ToastTone.WARNING, classifyToastTone("请先授予蓝牙权限"))
        assertEquals(ToastTone.WARNING, classifyToastTone("需要蓝牙权限才能扫描附近散热器"))
        assertEquals(ToastTone.WARNING, classifyToastTone("原生核心未加载，已进入离线演示占位模式"))
    }

    @Test
    fun `error messages map to ERROR`() {
        assertEquals(ToastTone.ERROR, classifyToastTone("连接散热器失败"))
        assertEquals(ToastTone.ERROR, classifyToastTone("连接失败，请确认蓝牙已开启并已授予权限"))
        assertEquals(ToastTone.ERROR, classifyToastTone("未找到可用的浏览器"))
        assertEquals(ToastTone.ERROR, classifyToastTone("无法创建会话（原生核心未加载）"))
        assertEquals(ToastTone.ERROR, classifyToastTone("设备已拒绝该操作"))
        assertEquals(ToastTone.ERROR, classifyToastTone("参数无效"))
        assertEquals(ToastTone.ERROR, classifyToastTone("功率超出范围"))
        assertEquals(ToastTone.ERROR, classifyToastTone("当前设备不支持该灯效"))
        assertEquals(ToastTone.ERROR, classifyToastTone("检查更新错误"))
    }

    @Test
    fun `unknown messages fall back to INFO`() {
        assertEquals(ToastTone.INFO, classifyToastTone("正在扫描附近设备"))
        assertEquals(ToastTone.INFO, classifyToastTone(""))
        assertEquals(ToastTone.INFO, classifyToastTone("   "))
    }

    @Test
    fun `auto dismiss duration depends on message length`() {
        assertEquals(2200L, toastDurationMs("散热器已连接"))
        assertEquals(2200L, toastDurationMs("连接已断开"))
        // Exactly 18 chars -> short window.
        assertEquals(2200L, toastDurationMs("一".repeat(18)))
        // 19 chars -> long window.
        assertEquals(2800L, toastDurationMs("一".repeat(19)))
        assertEquals(2800L, toastDurationMs("已切换到演示模式：飞智 B9X · 30W"))
        assertEquals(2800L, toastDurationMs("连接超时，请确认散热器已开机并靠近手机"))
    }
}
