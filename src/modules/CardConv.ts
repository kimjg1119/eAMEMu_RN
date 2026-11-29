import { NativeModules } from 'react-native';

const { CardConv } = NativeModules;

interface CardConvModule {
  convertSID: (sid: string) => Promise<string>;
  // Rejects with KONAMI_ID_FORMAT_ERROR, KONAMI_ID_CHECKSUM_ERROR or NOT_HCEF_CARD.
  convertKonamiID: (konamiId: string) => Promise<string>;
}

export default CardConv as CardConvModule;
