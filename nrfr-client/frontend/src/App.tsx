import React, {useCallback, useEffect, useState} from 'react';
import {
    CheckApps,
    GetDevices,
    InstallNrfr,
    InstallShizuku,
    SelectDevice,
    StartShizuku,
} from '../wailsjs/go/main/App';
import type {AppStatus, DeviceInfo, Step} from './types';
import {ErrorBoundary} from './components/layout/ErrorBoundary';
import {TitleBar} from './components/layout/TitleBar';
import StepIndicator from './components/layout/StepIndicator';
import {ErrorMessage} from './components/layout/ErrorMessage';
import DeviceSelection from './components/steps/DeviceSelection';
import AppCheck from './components/steps/AppCheck';
import AppInstall from './components/steps/AppInstall';
import ServiceStart from './components/steps/ServiceStart';
import Complete from './components/steps/Complete';
import {errorMessage} from './utils/deviceState';

const EMPTY_APP_STATUS: AppStatus = {
    shizuku: false,
    shizukuError: '',
    nrfr: {
        installed: false,
        needUpdate: false,
        version: '',
        error: '',
        updateError: '',
    },
    errors: [],
};

function normalizeAppStatus(status: AppStatus | null | undefined): AppStatus {
    if (!status) {
        return EMPTY_APP_STATUS;
    }
    return {
        shizuku: Boolean(status.shizuku),
        shizukuError: status.shizukuError || '',
        nrfr: {
            installed: Boolean(status.nrfr?.installed),
            needUpdate: Boolean(status.nrfr?.needUpdate),
            version: status.nrfr?.version || '',
            error: status.nrfr?.error || '',
            updateError: status.nrfr?.updateError || '',
        },
        errors: Array.isArray(status.errors) ? status.errors : [],
    };
}

function App() {
    const [step, setStep] = useState<Step>(1);
    const [maxVisitedStep, setMaxVisitedStep] = useState<Step>(1);
    const [devices, setDevices] = useState<DeviceInfo[]>([]);
    const [selectedDevice, setSelectedDevice] = useState<DeviceInfo | null>(null);
    const [appsStatus, setAppsStatus] = useState<AppStatus>(EMPTY_APP_STATUS);
    const [isLoading, setIsLoading] = useState(false);
    const [error, setError] = useState('');

    const goToStep = useCallback((next: Step) => {
        setStep(next);
        setMaxVisitedStep((prev) => (next > prev ? next : prev));
    }, []);

    const loadDevices = useCallback(async () => {
        try {
            setIsLoading(true);
            const deviceList = await GetDevices();
            setDevices(Array.isArray(deviceList) ? deviceList : []);
        } catch (err: unknown) {
            setError(errorMessage(err) || '获取设备列表失败');
            setDevices([]);
        } finally {
            setIsLoading(false);
        }
    }, []);

    useEffect(() => {
        void loadDevices();
    }, [loadDevices]);

    // 设备丢失时（例如在第 2~5 步被拔掉），自动回到步骤 1 重新选择
    useEffect(() => {
        if (!selectedDevice && step > 1) {
            setStep(1);
        }
    }, [selectedDevice, step]);

    const handleDeviceSelect = async (device: DeviceInfo): Promise<boolean> => {
        try {
            setIsLoading(true);
            setError('');
            await SelectDevice(device.serial);
            setSelectedDevice(device);
        } catch (err: unknown) {
            setError(errorMessage(err) || '选择设备失败');
            setSelectedDevice(null);
            return false;
        } finally {
            setIsLoading(false);
        }

        // 进入步骤 2 前检测应用状态；检测失败不阻止进入（AppCheck 会显示“检测失败”并允许重试）
        try {
            const status = await CheckApps();
            setAppsStatus(normalizeAppStatus(status));
        } catch (err: unknown) {
            setError(errorMessage(err) || '检查应用状态失败');
        }
        goToStep(2);
        return true;
    };

    const refreshAppsStatus = async () => {
        const status = await CheckApps();
        setAppsStatus(normalizeAppStatus(status));
        return normalizeAppStatus(status);
    };

    const handleInstallApps = async () => {
        try {
            setIsLoading(true);
            setError('');

            // 只安装必需的应用
            if (!appsStatus.shizuku) {
                await InstallShizuku();
            }
            if (!appsStatus.nrfr.installed) {
                await InstallNrfr();
            }

            // 检查安装结果
            const newStatus = await refreshAppsStatus();

            // 只验证必需应用是否安装成功
            if (!newStatus.shizuku || !newStatus.nrfr.installed) {
                setError('部分应用安装失败，请重试');
            }
        } catch (err: unknown) {
            setError(errorMessage(err) || '安装应用失败');
        } finally {
            setIsLoading(false);
        }
    };

    const handleUpdateApp = async () => {
        try {
            setIsLoading(true);
            setError('');

            // 执行更新
            await InstallNrfr();

            // 检查更新结果
            await refreshAppsStatus();
        } catch (err: unknown) {
            setError(errorMessage(err) || '更新应用失败');
        } finally {
            setIsLoading(false);
        }
    };

    const handleStartService = async () => {
        try {
            setIsLoading(true);
            setError('');
            await StartShizuku();
            goToStep(5);
        } catch (err: unknown) {
            setError(errorMessage(err) || '启动服务失败');
            throw err;
        } finally {
            setIsLoading(false);
        }
    };

    const handleAppCheck = async () => {
        setError('');
        try {
            await refreshAppsStatus();
        } catch (err: unknown) {
            const msg = errorMessage(err) || '检查应用状态失败';
            setError(msg);
            throw err instanceof Error ? err : new Error(msg);
        }
    };

    const handleNext = async (nextStep: Step) => {
        if (nextStep === 3) {
            // 在切换到步骤3之前先检查状态；检测失败时抛出，阻止继续
            await handleAppCheck();
        }
        goToStep(nextStep);
    };

    const handleStepClick = (target: number) => {
        if (target < 1 || target > 5 || target > maxVisitedStep || !selectedDevice) {
            return;
        }
        setError('');
        setStep(target as Step);
    };

    const renderStepContent = () => {
        if (!selectedDevice && step > 1) {
            return null;
        }

        switch (step) {
            case 1:
                return (
                    <DeviceSelection
                        devices={devices}
                        onSelect={handleDeviceSelect}
                        onRefresh={loadDevices}
                        isLoading={isLoading}
                        active={step === 1}
                    />
                );
            case 2:
                return (
                    <AppCheck
                        device={selectedDevice!}
                        appsStatus={appsStatus}
                        onNext={() => handleNext(3)}
                    />
                );
            case 3:
                return (
                    <AppInstall
                        device={selectedDevice!}
                        appsStatus={appsStatus}
                        isLoading={isLoading}
                        onInstall={handleInstallApps}
                        onUpdate={handleUpdateApp}
                        onNext={() => void handleNext(4)}
                    />
                );
            case 4:
                return (
                    <ServiceStart
                        device={selectedDevice!}
                        isLoading={isLoading}
                        onStart={handleStartService}
                    />
                );
            case 5:
                return <Complete device={selectedDevice!}/>;
            default:
                return null;
        }
    };

    return (
        <ErrorBoundary>
            <div className="h-screen bg-transparent">
                <TitleBar/>
                <div className="h-[calc(100vh-2rem)] bg-gradient-to-b from-white/40 to-white/20 backdrop-blur-lg p-6">
                    <div className="max-w-md mx-auto">
                        <StepIndicator
                            currentStep={step}
                            maxVisitedStep={maxVisitedStep}
                            onStepClick={handleStepClick}
                        />
                        <ErrorMessage message={error} onClose={() => setError('')}/>
                        <div className="bg-white/30 backdrop-blur-md rounded-xl p-6">
                            {renderStepContent()}
                        </div>
                    </div>
                </div>
            </div>
        </ErrorBoundary>
    );
}

export default App;
