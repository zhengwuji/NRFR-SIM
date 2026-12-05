import React, {useCallback, useEffect, useState} from 'react';
import type {DeviceInfo} from '../../types';
import {GetSimStatus, StartNrfr} from '../../../wailsjs/go/main/App';
import type {main} from '../../../wailsjs/go/models';

interface Props {
    device: DeviceInfo;
}

export const Complete: React.FC<Props> = ({device}) => {
    const [isStarting, setIsStarting] = useState(false);
    const [simList, setSimList] = useState<main.SimStatusInfo[]>([]);
    const [loadingSim, setLoadingSim] = useState(false);
    const [error, setError] = useState('');

    const loadSimStatus = useCallback(async () => {
        try {
            setLoadingSim(true);
            const list = await GetSimStatus();
            setSimList(Array.isArray(list) ? list : []);
        } catch {
            setSimList([]);
        } finally {
            setLoadingSim(false);
        }
    }, []);

    useEffect(() => {
        loadSimStatus();
    }, [loadSimStatus]);

    const handleStartNrfr = useCallback(async () => {
        try {
            setIsStarting(true);
            setError('');
            await StartNrfr();
        } catch (err: any) {
            setError(err.message || '启动 Nrfr 失败');
        } finally {
            setIsStarting(false);
        }
    }, []);

    return (
        <div className="space-y-4">
            <h2 className="text-xl font-semibold text-center">设置完成</h2>
            <div className="text-center text-sm text-gray-600 mb-2">
                当前设备：{device.model || '未知设备'} ({device.serial})
            </div>
            <div className="p-4 bg-white/50 backdrop-blur-sm rounded-lg text-center">
                <div className="text-green-600 font-medium text-lg">✓ 全部完成</div>
                <div className="text-gray-600 text-sm mt-1">现在可以在手机上使用 Nrfr 修改国家码</div>
            </div>

            <div className="p-3 bg-white/50 backdrop-blur-sm rounded-lg space-y-2 text-sm">
                <div className="flex items-center justify-between">
                    <span className="font-medium text-gray-700">当前 SIM 卡实时状态</span>
                    <button
                        type="button"
                        className="text-xs text-blue-600 hover:underline disabled:opacity-50"
                        disabled={loadingSim}
                        onClick={loadSimStatus}
                    >
                        {loadingSim ? '读取中...' : '刷新'}
                    </button>
                </div>
                {simList.length === 0 ? (
                    <div className="text-xs text-gray-500">未读取到 SIM 信息</div>
                ) : (
                    simList.map((sim) => (
                        <div key={sim.slot} className="flex items-center justify-between text-xs py-1 border-t border-gray-200/70">
                            <span>SIM {sim.slot} ({sim.carrierName || sim.mccMnc || sim.state})</span>
                            <span className="font-mono text-blue-700">
                                ISO: {sim.simIso || '-'} / Net: {sim.networkIso || '-'}
                            </span>
                        </div>
                    ))
                )}
            </div>

            {error && (
                <div className="p-3 bg-red-100 text-red-700 rounded-lg text-center text-sm">
                    {error}
                </div>
            )}

            <div className="space-y-2">
                <button
                    className="w-full bg-blue-500/80 hover:bg-blue-600/80 text-white font-medium py-2 px-4 rounded-lg transition-all flex items-center justify-center"
                    onClick={handleStartNrfr}
                    disabled={isStarting}
                >
                    {isStarting ? '启动中...' : '启动 Nrfr'}
                </button>
            </div>
        </div>
    );
};
