export namespace main {
	
	export class NrfrStatus {
	    installed: boolean;
	    needUpdate: boolean;
	    version: string;
	    error: string;
	    updateError: string;
	
	    static createFrom(source: any = {}) {
	        return new NrfrStatus(source);
	    }
	
	    constructor(source: any = {}) {
	        if ('string' === typeof source) source = JSON.parse(source);
	        this.installed = source["installed"];
	        this.needUpdate = source["needUpdate"];
	        this.version = source["version"];
	        this.error = source["error"];
	        this.updateError = source["updateError"];
	    }
	}
	export class AppStatus {
	    shizuku: boolean;
	    shizukuError: string;
	    nrfr: NrfrStatus;
	    errors: string[];
	
	    static createFrom(source: any = {}) {
	        return new AppStatus(source);
	    }
	
	    constructor(source: any = {}) {
	        if ('string' === typeof source) source = JSON.parse(source);
	        this.shizuku = source["shizuku"];
	        this.shizukuError = source["shizukuError"];
	        this.nrfr = this.convertValues(source["nrfr"], NrfrStatus);
	        this.errors = source["errors"];
	    }
	
	    convertValues(a: any, classs: any, asMap: boolean = false): any {
	        if (!a) {
	            return a;
	        }
	        if (a.slice && a.map) {
	            return (a as any[]).map(elem => this.convertValues(elem, classs));
	        } else if ("object" === typeof a) {
	            if (asMap) {
	                for (const key of Object.keys(a)) {
	                    a[key] = new classs(a[key]);
	                }
	                return a;
	            }
	            return new classs(a);
	        }
	        return a;
	    }
	}
	export class DeviceInfo {
	    serial: string;
	    state: string;
	    product: string;
	    model: string;
	
	    static createFrom(source: any = {}) {
	        return new DeviceInfo(source);
	    }
	
	    constructor(source: any = {}) {
	        if ('string' === typeof source) source = JSON.parse(source);
	        this.serial = source["serial"];
	        this.state = source["state"];
	        this.product = source["product"];
	        this.model = source["model"];
	    }
	}
	export class ResourceStatus {
	    name: string;
	    path: string;
	    exists: boolean;
	
	    static createFrom(source: any = {}) {
	        return new ResourceStatus(source);
	    }
	
	    constructor(source: any = {}) {
	        if ('string' === typeof source) source = JSON.parse(source);
	        this.name = source["name"];
	        this.path = source["path"];
	        this.exists = source["exists"];
	    }
	}
	export class EnvironmentCheck {
	    clientVersion: string;
	    os: string;
	    arch: string;
	    adbPath: string;
	    adbAvailable: boolean;
	    adbVersion: string;
	    adbServerAddress: string;
	    adbServerVersion: string;
	    adbError: string;
	    resources: ResourceStatus[];
	    resourcesDir: string;
	    deviceSelected: boolean;
	    deviceSerial: string;
	    deviceState: string;
	    deviceConnected: boolean;
	    shizukuInstalled: boolean;
	    shizukuRunning: boolean;
	    shizukuError: string;
	    nrfrInstalled: boolean;
	    nrfrVersion: string;
	    nrfrError: string;
	    configDir: string;
	    generatedAt: string;
	
	    static createFrom(source: any = {}) {
	        return new EnvironmentCheck(source);
	    }
	
	    constructor(source: any = {}) {
	        if ('string' === typeof source) source = JSON.parse(source);
	        this.clientVersion = source["clientVersion"];
	        this.os = source["os"];
	        this.arch = source["arch"];
	        this.adbPath = source["adbPath"];
	        this.adbAvailable = source["adbAvailable"];
	        this.adbVersion = source["adbVersion"];
	        this.adbServerAddress = source["adbServerAddress"];
	        this.adbServerVersion = source["adbServerVersion"];
	        this.adbError = source["adbError"];
	        this.resources = this.convertValues(source["resources"], ResourceStatus);
	        this.resourcesDir = source["resourcesDir"];
	        this.deviceSelected = source["deviceSelected"];
	        this.deviceSerial = source["deviceSerial"];
	        this.deviceState = source["deviceState"];
	        this.deviceConnected = source["deviceConnected"];
	        this.shizukuInstalled = source["shizukuInstalled"];
	        this.shizukuRunning = source["shizukuRunning"];
	        this.shizukuError = source["shizukuError"];
	        this.nrfrInstalled = source["nrfrInstalled"];
	        this.nrfrVersion = source["nrfrVersion"];
	        this.nrfrError = source["nrfrError"];
	        this.configDir = source["configDir"];
	        this.generatedAt = source["generatedAt"];
	    }
	
	    convertValues(a: any, classs: any, asMap: boolean = false): any {
	        if (!a) {
	            return a;
	        }
	        if (a.slice && a.map) {
	            return (a as any[]).map(elem => this.convertValues(elem, classs));
	        } else if ("object" === typeof a) {
	            if (asMap) {
	                for (const key of Object.keys(a)) {
	                    a[key] = new classs(a[key]);
	                }
	                return a;
	            }
	            return new classs(a);
	        }
	        return a;
	    }
	}
	export class LogEntry {
	    time: string;
	    level: string;
	    message: string;
	
	    static createFrom(source: any = {}) {
	        return new LogEntry(source);
	    }
	
	    constructor(source: any = {}) {
	        if ('string' === typeof source) source = JSON.parse(source);
	        this.time = source["time"];
	        this.level = source["level"];
	        this.message = source["message"];
	    }
	}
	export class ProfileSyncResult {
	    success: boolean;
	    action: string;
	    count: number;
	    source: string;
	    target: string;
	    message: string;
	
	    static createFrom(source: any = {}) {
	        return new ProfileSyncResult(source);
	    }
	
	    constructor(source: any = {}) {
	        if ('string' === typeof source) source = JSON.parse(source);
	        this.success = source["success"];
	        this.action = source["action"];
	        this.count = source["count"];
	        this.source = source["source"];
	        this.target = source["target"];
	        this.message = source["message"];
	    }
	}
	export class SimActionResult {
	    success: boolean;
	    country: string;
	    action: string;
	    message: string;
	    output: string;
	
	    static createFrom(source: any = {}) {
	        return new SimActionResult(source);
	    }
	
	    constructor(source: any = {}) {
	        if ('string' === typeof source) source = JSON.parse(source);
	        this.success = source["success"];
	        this.country = source["country"];
	        this.action = source["action"];
	        this.message = source["message"];
	        this.output = source["output"];
	    }
	}
	export class SimStatusInfo {
	    slot: number;
	    simIso: string;
	    networkIso: string;
	    carrierName: string;
	    networkOperatorName: string;
	    mccMnc: string;
	    mcc: string;
	    mnc: string;
	    state: string;
	
	    static createFrom(source: any = {}) {
	        return new SimStatusInfo(source);
	    }
	
	    constructor(source: any = {}) {
	        if ('string' === typeof source) source = JSON.parse(source);
	        this.slot = source["slot"];
	        this.simIso = source["simIso"];
	        this.networkIso = source["networkIso"];
	        this.carrierName = source["carrierName"];
	        this.networkOperatorName = source["networkOperatorName"];
	        this.mccMnc = source["mccMnc"];
	        this.mcc = source["mcc"];
	        this.mnc = source["mnc"];
	        this.state = source["state"];
	    }
	}
	export class WirelessEndpoint {
	    address: string;
	    lastConnected: string;
	
	    static createFrom(source: any = {}) {
	        return new WirelessEndpoint(source);
	    }
	
	    constructor(source: any = {}) {
	        if ('string' === typeof source) source = JSON.parse(source);
	        this.address = source["address"];
	        this.lastConnected = source["lastConnected"];
	    }
	}

}
