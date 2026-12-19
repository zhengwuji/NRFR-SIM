import type {main} from '../../wailsjs/go/models';

export type DeviceInfo = main.DeviceInfo;
export type SimStatusInfo = main.SimStatusInfo;
export type SimActionResult = main.SimActionResult;
export type ProfileSyncResult = main.ProfileSyncResult;
export type WirelessEndpoint = main.WirelessEndpoint;
export type LogEntry = main.LogEntry;
export type EnvironmentCheck = main.EnvironmentCheck;
export type ResourceStatus = main.ResourceStatus;
export type NrfrStatus = main.NrfrStatus;

export interface AppStatus {
    shizuku: boolean;
    shizukuError: string;
    nrfr: NrfrStatus;
    errors: string[];
}

export interface DeviceStateMeta {
    ok: boolean;
    label: string;
    hint: string;
}

export type Step = 1 | 2 | 3 | 4 | 5;
