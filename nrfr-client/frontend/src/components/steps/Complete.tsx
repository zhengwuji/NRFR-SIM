import { useCallback, useEffect, useState } from "react";
import {GetSimStatus, StartNrfr} from "../../../wailsjs/go/main/App";
import type {DeviceInfo, SimStatusInfo} from "../../types";
import {errorMessage} from "../../utils/deviceState";
import SimManager from "./SimManager";

interface CompleteProps {
    device: DeviceInfo | null;
}

function Complete({device}: CompleteProps) {
    const [isStarting, setIsStarting] = useState(false);
    const [simList, setSimList] = useState<SimStatusInfo[]>([]);
    const [loadingSim, setLoadingSim] = useState(false);
    const [simError, setSimError] = useState('');
    const [error, setError] = useState('');

    const loadSimStatus = useCallback(async () => {
        if (!device) {
            setSimList([]);
            setSimError('未选择设备，请返回步骤 1 选择设备');
            return;
        }
        setLoadingSim(true);
        setSimError('');
        try {
            const list = await GetSimStatus();
            setSimList(list || []);
        } catch (err) {
            // 不再静默吞错：错误必须展示给用户
            setSimList([]);
            setSimError(errorMessage(err) || '读取 SIM 状态失败');
        } finally {
            setLoadingSim(false);
        }
    }, [device]);

    useEffect(() => {
        void loadSimStatus();
    }, [loadSimStatus]);

    const handleStartNrfr = async () => {
        if (isStarting) {
            return;
        }
        setIsStarting(true);
        setError('');
        try {
            await StartNrfr();
        } catch (err) {
            setError(errorMessage(err) || '启动 Nrfr 失败');
        } finally {
            setIsStarting(false);
        }
    };

    return (
        <div>
            <div className="text-center mb-6">
                <div className="w-16 h-16 bg-green-100 rounded-full flex items-center justify-center mx-auto mb-3">
                    <svg className="w-8 h-8 text-green-500" fill="none" stroke="currentColor" viewBox="0 0 24 24">
                        <path strokeLinecap="round" strokeLinejoin="round" strokeWidth={2} d="M5 13l4 4L19 7"/>
                    </svg>
                </div>
                <h2 className="text-lg font-semibold text-gray-800">设置完成</h2>
                <p className="text-sm text-gray-500 mt-1">
                    当前设备：{device ? `${device.model || device.product || '未知设备'} (${device.serial})` : '未选择'}
                </p>
            </div>

            <div className="p-4 bg-white/50 backdrop-blur-sm rounded-lg border border-gray-200/70 mb-4">
                <h3 className="font-medium text-green-800 mb-1">全部完成</h3>
                <p className="text-sm text-green-600">现在可以在手机上使用 Nrfr 修改国家码，也可以在下方直接从电脑端管理。</p>
            </div>

            <SimManager
                simList={simList}
                loading={loadingSim}
                error={simError}
                onRefresh={loadSimStatus}
            />

            {error && (
                <div className="mt-4 p-3 bg-red-50 border border-red-200 rounded-lg text-sm text-red-700 break-all" role="alert">
                    {error}
                </div>
            )}

            <button
                type="button"
                onClick={handleStartNrfr}
                disabled={isStarting || !device}
                className="w-full mt-6 py-2.5 px-4 bg-blue-500 hover:bg-blue-600 text-white font-medium rounded-lg transition-colors disabled:bg-gray-300"
            >
                {isStarting ? '正在启动...' : '启动 Nrfr'}
            </button>
        </div>
    );
}

export default Complete;
