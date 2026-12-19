import type {DeviceStateMeta} from '../types';

/**
 * 把 adb 设备 state 翻译成中文标签与引导提示。
 * 只有 state === "device" 才允许进入下一步。
 */
export function getDeviceStateMeta(state?: string | null): DeviceStateMeta {
    const s = (state || '').trim().toLowerCase();
    switch (s) {
        case 'device':
            return {ok: true, label: '已连接', hint: ''};
        case 'unauthorized':
            return {
                ok: false,
                label: '未授权',
                hint: '请在手机上点击“允许 USB 调试”（建议勾选“始终允许使用这台计算机进行调试”），然后点击刷新',
            };
        case 'offline':
            return {
                ok: false,
                label: '离线',
                hint: '设备已离线，请重插数据线（或重新连接无线 ADB）后点击刷新',
            };
        case 'authorizing':
            return {ok: false, label: '授权中', hint: '等待手机确认 USB 调试授权，请稍候…'};
        case 'connecting':
            return {ok: false, label: '连接中', hint: '正在连接设备，请稍候…'};
        case 'no permissions':
            return {
                ok: false,
                label: '无权限',
                hint: '系统未授予 USB 访问权限：请检查数据线/驱动，或改用无线 ADB 连接',
            };
        case 'recovery':
            return {ok: false, label: 'Recovery', hint: '设备处于 Recovery 模式，请重启进入系统后再连接'};
        case 'sideload':
            return {ok: false, label: 'Sideload', hint: '设备处于 Sideload 模式，请重启进入系统后再连接'};
        case 'bootloader':
            return {ok: false, label: 'Bootloader', hint: '设备处于 Bootloader 模式，请重启进入系统后再连接'};
        case 'host':
            return {ok: false, label: 'Host', hint: '设备处于 Host 模式，请切换为正常系统模式'};
        default:
            return {
                ok: false,
                label: s ? s : '未知状态',
                hint: `设备状态异常（${s || '未知'}），请检查数据线与 USB 调试授权后重试`,
            };
    }
}

/** 从任意错误值中提取可读的中文消息。 */
export function errorMessage(err: unknown): string {
    if (err == null) {
        return '';
    }
    if (typeof err === 'string') {
        return err;
    }
    if (err instanceof Error) {
        return err.message;
    }
    if (typeof err === 'object' && 'message' in err) {
        return String((err as {message: unknown}).message);
    }
    return String(err);
}
