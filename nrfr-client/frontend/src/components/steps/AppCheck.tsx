import { useEffect, useState } from "react";
import type {AppStatus, DeviceInfo} from "../../types";
import {errorMessage} from "../../utils/deviceState";

interface AppCheckProps {
    device: DeviceInfo | null;
    appsStatus: AppStatus;
    onNext: () => Promise<void> | void;
}

function StatusBadge({ok, error}: {ok: boolean; error?: string}) {
    if (error) {
        return (
            <span className="inline-flex items-center px-2 py-0.5 rounded-full text-xs font-medium bg-amber-100 text-amber-800">
                检测失败
            </span>
        );
    }
    return (
        <span className={`inline-flex items-center px-2 py-0.5 rounded-full text-xs font-medium ${ok ? 'bg-green-100 text-green-700' : 'bg-red-100 text-red-700'}`}>
            {ok ? '已安装' : '未安装'}
        </span>
    );
}

function AppCheck({device, appsStatus, onNext}: AppCheckProps) {
    const [isConfirming, setIsConfirming] = useState(false);
    const [localError, setLocalError] = useState('');

    useEffect(() => {
        setIsConfirming(false);
        setLocalError('');
    }, [device?.serial]);

    const hasErrors = Boolean(appsStatus.shizukuError || appsStatus.nrfr.error || appsStatus.nrfr.updateError || (appsStatus.errors && appsStatus.errors.length > 0));

    const handleConfirm = async () => {
        if (isConfirming) {
            return;
        }
        setIsConfirming(true);
        setLocalError('');
        try {
            await onNext();
        } catch (err) {
            setIsConfirming(false);
            setLocalError(errorMessage(err) || '检测应用状态失败，请重试');
        }
    };

    return (
        <div>
            <h2 className="text-lg font-semibold text-gray-800 mb-1">应用检测</h2>
            <p className="text-sm text-gray-500 mb-4">检测设备上是否已安装必需应用</p>

            <div className="p-4 bg-white/50 backdrop-blur-sm rounded-lg border border-gray-200/70">
                <div className="flex items-center justify-between py-2">
                    <div>
                        <p className="text-sm font-medium text-gray-800">Shizuku</p>
                        {appsStatus.shizukuError && (
                            <p className="text-xs text-amber-700 mt-1 max-w-[220px] break-all">检测 Shizuku 失败：{appsStatus.shizukuError}</p>
                        )}
                    </div>
                    <div className="flex items-center gap-2">
                        <StatusBadge ok={appsStatus.shizuku} error={appsStatus.shizukuError}/>
                        {appsStatus.shizuku && !appsStatus.shizukuError && (
                            <svg className="w-5 h-5 text-green-500" fill="none" stroke="currentColor" viewBox="0 0 24 24">
                                <path strokeLinecap="round" strokeLinejoin="round" strokeWidth={2} d="M5 13l4 4L19 7"/>
                            </svg>
                        )}
                    </div>
                </div>

                <div className="flex items-center justify-between py-2 border-t border-gray-100">
                    <div>
                        <p className="text-sm font-medium text-gray-800">Nrfr</p>
                        {appsStatus.nrfr.installed && appsStatus.nrfr.version && !appsStatus.nrfr.error && (
                            <p className="text-xs text-gray-500 mt-1">已安装版本：{appsStatus.nrfr.version}</p>
                        )}
                        {appsStatus.nrfr.needUpdate && !appsStatus.nrfr.error && (
                            <p className="text-xs text-blue-600 mt-1">发现新版本，可在下一步更新</p>
                        )}
                        {appsStatus.nrfr.error && (
                            <p className="text-xs text-amber-700 mt-1 max-w-[220px] break-all">检测 Nrfr 失败：{appsStatus.nrfr.error}</p>
                        )}
                        {appsStatus.nrfr.updateError && !appsStatus.nrfr.error && (
                            <p className="text-xs text-amber-700 mt-1 max-w-[220px] break-all">检查 Nrfr 更新失败：{appsStatus.nrfr.updateError}</p>
                        )}
                    </div>
                    <div className="flex items-center gap-2">
                        <StatusBadge ok={appsStatus.nrfr.installed} error={appsStatus.nrfr.error}/>
                        {appsStatus.nrfr.installed && !appsStatus.nrfr.error && (
                            <svg className="w-5 h-5 text-green-500" fill="none" stroke="currentColor" viewBox="0 0 24 24">
                                <path strokeLinecap="round" strokeLinejoin="round" strokeWidth={2} d="M5 13l4 4L19 7"/>
                            </svg>
                        )}
                    </div>
                </div>
            </div>

            {hasErrors && (
                <div className="mt-3 rounded-lg bg-amber-50 px-3 py-2 text-xs text-amber-800" role="alert">
                    部分应用状态检测失败（并非“未安装”），请检查数据线/ADB 连接后重试。
                </div>
            )}
            {localError && (
                <div className="mt-3 rounded-lg bg-red-50 px-3 py-2 text-sm text-red-700" role="alert">
                    {localError}
                </div>
            )}

            <div className="mt-6">
                <button
                    type="button"
                    onClick={handleConfirm}
                    disabled={isConfirming}
                    className={`w-full py-2.5 px-4 rounded-lg font-medium transition-colors ${
                        isConfirming
                            ? 'bg-green-500 text-white cursor-default'
                            : 'bg-blue-500 hover:bg-blue-600 text-white'
                    } disabled:opacity-80`}
                >
                    {isConfirming ? '已确认' : '确认并继续'}
                </button>
            </div>
        </div>
    );
}

export default AppCheck;
