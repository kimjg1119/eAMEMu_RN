import { useEffect, useState } from 'react';
import { DeviceEventEmitter, NativeModules } from 'react-native';

const { Hcef } = NativeModules;

interface HcefModule {
  support: boolean;
  enabled: boolean;

  getActiveSid: () => Promise<string | null>;
  enableService: (sid: string) => Promise<true>;
  disableService: () => Promise<true>;
}

const ACTIVE_SID_CHANGED = 'HcefActiveSidChanged';

/**
 * Card number that is currently being emulated, or null. The native module owns this value and
 * reports every change, including when the system turns emulation off on its own.
 */
export const useHcefActiveSid = () => {
  const [activeSid, setActiveSid] = useState<string | null>(null);

  useEffect(() => {
    let receivedEvent = false;
    const subscription = DeviceEventEmitter.addListener(
      ACTIVE_SID_CHANGED,
      (sid: string | null) => {
        receivedEvent = true;
        setActiveSid(sid);
      },
    );
    Hcef.getActiveSid().then((sid: string | null) => {
      if (!receivedEvent) {
        setActiveSid(sid);
      }
    });
    return () => subscription.remove();
  }, []);

  return activeSid;
};

export default Hcef as HcefModule;
