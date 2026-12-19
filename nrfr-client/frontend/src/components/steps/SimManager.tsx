import { useState } from "react";
import {
    ApplySimPreset,
    ExportProfilesBackup,
    ImportProfilesBackup,
    PushProfilesToPhone,
    SyncProfilesFromPhone,
} from "../../../wailsjs/go/main/App";
import type {ProfileSyncResult, SimActionResult, SimStatusInfo} from "../../types";
import {errorMessage} from "../../utils/deviceState";

interface SimManagerProps {
    simList: SimStatusInfo[];
    loading: boolean;
    error: string;
    onRefresh: () => Promise<void> | void;
}

interface PresetOption {
    code: string;
    label: string;
    hint: string;
}

const PRESETS: PresetOption[] = [
    {code: 'JP', label: '日本', hint: 'JP'},
    {code: 'US', label: '美国', hint: 'US'},
    {code: 'GB', label: '英国', hint: 'GB'},
    {code: 'SG', label: '新加坡', hint: 'SG'},
    {code: 'RESTORE', label: '还原默认', hint: '恢复原始设置'},
];

function SimManager({simList, loading, error, onRefresh}: SimManagerProps) {
    const [busyCode, setBusyCode] = useState('');
    const [result, setResult] = useState<{ok: boolean; text: string} | null>(null);
    const [customCode, setCustomCode] = useState('');
    const [syncBusy, setSyncBusy] = useState('');
    const [syncResult, setSyncResult] = useState<{ok: boolean; text: string} | null>(null);

    const applyPreset = async (code: string, label: string) => {
        const normalized = code.trim().toUpperCase();
        if (normalized !== 'RESTORE' && !/^[A-Z]{2}$/.test(normalized)) {
            setResult({ok: false, text: '国家码应为 2 位字母代码（如 JP、US、GB）'});
            return;
        }
        setBusyCode(normalized);
        setResult(null);
        try {
            const res: SimActionResult = await ApplySimPreset(normalized);
            if (res && res.success) {
                setResult({ok: true, text: res.message || `已下发 ${label}（${normalized}）`});
                await onRefresh();
            } else {
                setResult({ok: false, text: (res && res.message) || '手机端未确认执行，请查看手机状态'});
            }
        } catch (err) {
            setResult({ok: false, text: errorMessage(err) || '下发失败'});
        } finally {
            setBusyCode('');
        }
    };

    const handleCustomApply = async () => {
        const normalized = customCode.trim().toUpperCase();
        if (!/^[A-Z]{2}$/.test(normalized)) {
            setResult({ok: false, text: '请输入 2 位国家码（ISO 3166-1 alpha-2，例如 JP、US、GB、SG）'});
            return;
        }
        await applyPreset(normalized, `自定义 ${normalized}`);
    };

    const runSync = async (
        key: string,
        label: string,
        call: () => Promise<ProfileSyncResult>,
    ) => {
        setSyncBusy(key);
        setSyncResult(null);
        try {
            const res = await call();
            if (res && res.success) {
                const extra = res.count > 0 ? `（${res.count} 个方案）` : '';
                setSyncResult({ok: true, text: `${res.message || label + '成功'}${extra}`});
            } else {
                setSyncResult({ok: false, text: (res && res.message) || `${label}未完成`});
            }
        } catch (err) {
            setSyncResult({ok: false, text: errorMessage(err) || `${label}失败`});
        } finally {
            setSyncBusy('');
        }
    };

    const anyBusy = busyCode !== '' || syncBusy !== '' || loading;

    return (
        <div className="space-y-4">
            {/* 当前 SIM 诊断 */}
            <div className="p-4 bg-white/50 backdrop-blur-sm rounded-lg border border-gray-200/70">
                <div className="flex items-center justify-between mb-2">
                    <h3 className="font-medium text-gray-800">当前 SIM 卡实时状态</h3>
                    <button
                        type="button"
                        onClick={() => void onRefresh()}
                        disabled={loading}
                        className="px-2.5 py-1 text-xs font-medium text-blue-600 hover:text-blue-800 border border-blue-200 rounded disabled:text-gray-400"
                    >
                        {loading ? '刷新中...' : '刷新'}
                    </button>
                </div>

                {error && (
                    <div className="rounded-lg bg-red-50 px-3 py-2 text-sm text-red-700 break-all mb-2" role="alert">
                        读取 SIM 状态失败：{error}
                    </div>
                )}

                {!error && simList.length === 0 && (
                    <p className="text-sm text-gray-500">
                        {loading ? '正在读取 SIM 状态...' : '未读取到 SIM 信息'}
                    </p>
                )}

                {simList.length > 0 && (
                    <ul className="space-y-2">
                        {simList.map((sim) => (
                            <li key={sim.slot} className="rounded-lg bg-white/70 px-3 py-2 text-sm">
                                <div className="flex items-center justify-between">
                                    <span className="font-medium text-gray-800">
                                        SIM {sim.slot}
                                        {sim.carrierName ? `（${sim.carrierName}）` : sim.state ? `（${sim.state}）` : ''}
                                    </span>
                                    <span className="text-xs text-gray-500">MCC/MNC: {sim.mccMnc || '-'}</span>
                                </div>
                                <div className="mt-1 grid grid-cols-2 gap-x-3 gap-y-0.5 text-xs text-gray-600">
                                    <span>SIM 国家码（simCountryIso）：{sim.simIso || '-'}</span>
                                    <span>网络国家码（networkCountryIso）：{sim.networkIso || '-'}</span>
                                    <span>运营商：{sim.networkOperatorName || sim.carrierName || '-'}</span>
                                    <span>MCC: {sim.mcc || '-'} / MNC: {sim.mnc || '-'}</span>
                                    <span>状态：{sim.state || '-'}</span>
                                </div>
                            </li>
                        ))}
                    </ul>
                )}
            </div>

            {/* 一键下发预设 */}
            <div className="p-4 bg-white/50 backdrop-blur-sm rounded-lg border border-gray-200/70">
                <h3 className="font-medium text-gray-800 mb-1">一键修改国家码（免碰手机 UI）</h3>
                <p className="text-xs text-gray-500 mb-3 leading-5">
                    通过本机 Nrfr 的自动化广播下发，需要在 Nrfr 应用里开启「外部自动化控制」。
                </p>

                <div className="flex flex-wrap gap-2">
                    {PRESETS.map((preset) => (
                        <button
                            key={preset.code}
                            type="button"
                            disabled={anyBusy}
                            onClick={() => void applyPreset(preset.code, preset.label)}
                            className={`px-3 py-1.5 text-sm font-medium rounded-lg border transition-colors disabled:opacity-50 ${
                                preset.code === 'RESTORE'
                                    ? 'bg-amber-50 border-amber-200 text-amber-800 hover:bg-amber-100'
                                    : 'bg-white border-gray-200 text-gray-800 hover:bg-blue-50 hover:border-blue-300'
                            }`}
                        >
                            {busyCode === preset.code ? '下发中...' : `${preset.label} (${preset.hint})`}
                        </button>
                    ))}
                </div>

                <div className="mt-3 flex gap-2">
                    <input
                        type="text"
                        value={customCode}
                        onChange={(e) => setCustomCode(e.target.value.toUpperCase().replace(/[^A-Z]/g, '').slice(0, 2))}
                        placeholder="自定义国家码（如 JP / DE）"
                        maxLength={2}
                        aria-label="自定义国家码"
                        className="flex-1 min-w-0 px-3 py-2 text-sm bg-white border border-gray-200 rounded-lg focus:outline-none focus:ring-2 focus:ring-blue-500"
                    />
                    <button
                        type="button"
                        disabled={anyBusy || customCode.trim().length !== 2}
                        onClick={() => void handleCustomApply()}
                        className="shrink-0 px-3 py-2 bg-blue-500 hover:bg-blue-600 text-white text-sm font-medium rounded-lg disabled:bg-gray-300"
                    >
                        {busyCode === customCode.trim().toUpperCase() && customCode.trim() !== '' ? '下发中...' : '下发自定义'}
                    </button>
                </div>

                {result && (
                    <div
                        className={`mt-3 rounded-lg px-3 py-2 text-sm break-all ${result.ok ? 'bg-green-50 text-green-700' : 'bg-red-50 text-red-700'}`}
                        role={result.ok ? 'status' : 'alert'}
                    >
                        {result.text}
                    </div>
                )}
            </div>

            {/* 方案备份/导入 */}
            <div className="p-4 bg-white/50 backdrop-blur-sm rounded-lg border border-gray-200/70">
                <h3 className="font-medium text-gray-800 mb-1">nrfr-profiles.json 方案同步与备份</h3>
                <p className="text-xs text-gray-500 mb-3 leading-5">
                    从手机拉取 / 推送到手机 / 导出到电脑 / 从电脑导入，全部通过 ADB 与已选设备交互。
                </p>
                <div className="grid grid-cols-2 gap-2">
                    <button
                        type="button"
                        disabled={anyBusy}
                        onClick={() => void runSync('pull', '从手机读取方案', SyncProfilesFromPhone)}
                        className="py-2 px-3 bg-white border border-gray-200 hover:bg-blue-50 text-sm font-medium text-gray-800 rounded-lg disabled:opacity-50"
                    >
                        {syncBusy === 'pull' ? '读取中...' : '从手机读取方案'}
                    </button>
                    <button
                        type="button"
                        disabled={anyBusy}
                        onClick={() => void runSync('push', '推送方案到手机', PushProfilesToPhone)}
                        className="py-2 px-3 bg-white border border-gray-200 hover:bg-blue-50 text-sm font-medium text-gray-800 rounded-lg disabled:opacity-50"
                    >
                        {syncBusy === 'push' ? '推送中...' : '推送方案到手机'}
                    </button>
                    <button
                        type="button"
                        disabled={anyBusy}
                        onClick={() => void runSync('export', '导出方案备份', ExportProfilesBackup)}
                        className="py-2 px-3 bg-white border border-gray-200 hover:bg-blue-50 text-sm font-medium text-gray-800 rounded-lg disabled:opacity-50"
                    >
                        {syncBusy === 'export' ? '导出中...' : '导出方案到电脑'}
                    </button>
                    <button
                        type="button"
                        disabled={anyBusy}
                        onClick={() => void runSync('import', '导入方案备份', ImportProfilesBackup)}
                        className="py-2 px-3 bg-white border border-gray-200 hover:bg-blue-50 text-sm font-medium text-gray-800 rounded-lg disabled:opacity-50"
                    >
                        {syncBusy === 'import' ? '导入中...' : '从电脑导入方案'}
                    </button>
                </div>
                {syncResult && (
                    <div
                        className={`mt-3 rounded-lg px-3 py-2 text-sm break-all ${syncResult.ok ? 'bg-green-50 text-green-700' : 'bg-amber-50 text-amber-800'}`}
                        role={syncResult.ok ? 'status' : 'alert'}
                    >
                        {syncResult.text}
                    </div>
                )}
            </div>
        </div>
    );
}

export default SimManager;
