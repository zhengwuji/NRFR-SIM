import { useEffect, useState } from "react";
import type {DeviceInfo} from "../../types";
import {errorMessage} from "../../utils/deviceState";

interface ServiceStartProps {
    device: DeviceInfo | null;
    isLoading: boolean;
    onStart: () => Promise<void>;
}

function ServiceStart({device, isLoading, onStart}: ServiceStartProps) {
    const [isConfirmed, setIsConfirmed] = useState(false);
    const [error, setError] = useState('');

    useEffect(() => {
        setIsConfirmed(false);
        setError('');
    }, [device?.serial]);

    const handleConfirm = async () => {
        if (isLoading || isConfirmed) {
            return;
        }
        setIsConfirmed(true);
        setError('');
        try {
            await onStart();
        } catch (err) {
            // 启动失败必须复位，否则按钮会永久禁用且停留在“已确认”
            setIsConfirmed(false);
            setError(`启动 Shizuku 服务失败：${errorMessage(err) || '未知错误'}`);
            throw err;
        }
    };

    return (
        <div>
            <h2 className="text-lg font-semibold text-gray-800 mb-1">启动服务</h2>
            <p className="text-sm text-gray-500 mb-4">启动 Shizuku 服务以提供必要权限</p>

            <div className="p-4 bg-white/50 backdrop-blur-sm rounded-lg border border-gray-200/70">
                <div className="flex items-start gap-3">
                    <div className="mt-0.5">
                        {isLoading ? (
                            <svg className="animate-spin h-5 w-5 text-blue-500" xmlns="http://www.w3.org/2000/svg" fill="none" viewBox="0 0 24 24">
                                <circle className="opacity-25" cx="12" cy="12" r="10" stroke="currentColor" strokeWidth="4"/>
                                <path className="opacity-75" fill="currentColor" d="M4 12a8 8 0 018-8V0C5.373 0 0 5.373 0 12h4zm2 5.291A7.962 7.962 0 014 12H0c0 3.042 1.135 5.824 3 7.938l3-2.647z"/>
                            </svg>
                        ) : (
                            <div className="w-5 h-5 rounded-full bg-blue-100 flex items-center justify-center">
                                <div className="w-2 h-2 rounded-full bg-blue-500"/>
                            </div>
                        )}
                    </div>
                    <div className="flex-1">
                        <h3 className="font-medium text-gray-800 mb-1">准备启动 Shizuku 服务</h3>
                        <p className="text-sm text-gray-500">
                            在手机上安装并打开 Shizuku 应用，然后返回此页面继续。如果遇到权限弹窗，请点击允许。
                        </p>
                    </div>
                </div>
            </div>

            {error && (
                <div className="mt-4 rounded-lg bg-red-50 px-3 py-2 text-sm text-red-700 break-all" role="alert">
                    {error}
                </div>
            )}

            <button
                type="button"
                onClick={handleConfirm}
                disabled={isLoading || isConfirmed}
                className={`w-full mt-6 py-2.5 px-4 font-medium rounded-lg transition-colors ${
                    isConfirmed
                        ? 'bg-green-500 text-white cursor-default'
                        : 'bg-blue-500 hover:bg-blue-600 text-white'
                } disabled:opacity-70`}
            >
                {isLoading ? '启动中...' : isConfirmed ? '已确认' : '确认并启动'}
            </button>
        </div>
    );
}

export default ServiceStart;
