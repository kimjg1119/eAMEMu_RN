import React, { useCallback, useEffect, useRef } from 'react';
import {
  View,
  Alert,
  StyleSheet,
  FlatList,
  ActivityIndicator,
} from 'react-native';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { FontAwesome5 } from '@react-native-vector-icons/fontawesome5/static';
import { Shadow } from 'react-native-shadow-2';
import {
  NativeStackNavigationProp,
  NativeStackScreenProps,
} from '@react-navigation/native-stack';
import { useNavigation } from '@react-navigation/native';
import styled from 'styled-components/native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';

import Hcef, { useHcefActiveSid } from '../modules/Hcef';
import CardView from '../components/Card';
import { Card } from '../types';
import { getCards, removeCard } from '../data/cards';
import { RootStackParams } from '../../App';
import { useTranslation } from 'react-i18next';

const Container = styled(View)`
  flex: 1;
  background-color: ${props => props.theme.colors.background};
  justify-content: center;
  align-items: center;
`;

const PlaceholderText = styled.Text`
  font-size: 14px;
  color: ${props => props.theme.colors.placeholder};
`;

const AddButton = styled.TouchableOpacity`
  background-color: ${props => props.theme.colors.card};
  justify-content: center;
  align-items: center;
  width: 64px;
  height: 64px;
`;

const AddButtonIcon = styled(FontAwesome5).attrs({
  name: 'plus',
  iconStyle: 'solid',
})`
  color: ${props => props.theme.colors.primary};
  font-size: 24px;
`;

const ListSeparator = styled.View`
  height: 16px;
`;

const CardList = (props: { cards: Card[] }) => {
  const navigation =
    useNavigation<NativeStackNavigationProp<RootStackParams>>();
  const cards = props.cards;
  const activeSid = useHcefActiveSid();
  const toggling = useRef(false);

  const { t } = useTranslation();
  const insets = useSafeAreaInsets();

  const toggleHcef = useCallback(
    async (index: number) => {
      const card = cards[index];
      if (card === undefined || toggling.current) {
        return;
      }
      // The native module reports the resulting state through useHcefActiveSid.
      toggling.current = true;
      try {
        if (card.sid === activeSid) {
          await Hcef.disableService();
        } else {
          await Hcef.enableService(card.sid);
        }
      } catch (e) {
        // The UI follows the native state, so only explain why nothing changed.
        const code = (e as { code?: string }).code;
        if (code === 'NFC_OFF') {
          Alert.alert(t('alert.title.error'), t('alert.body.nfc_off'), [
            { text: t('alert.button.confirm') },
          ]);
        } else if (code === 'BUSY') {
          Alert.alert(t('alert.title.error'), t('alert.body.reader_busy'), [
            { text: t('alert.button.confirm') },
          ]);
        }
      } finally {
        toggling.current = false;
      }
    },
    [t, cards, activeSid],
  );

  // Stop emulating a card that was deleted or whose number was changed.
  useEffect(() => {
    if (activeSid !== null && !cards.some(card => card.sid === activeSid)) {
      Hcef.disableService();
    }
  }, [cards, activeSid]);

  const queryClient = useQueryClient();
  const deleteMutation = useMutation({
    mutationFn: (index: number) => removeCard(index),
    onSuccess: () => {
      queryClient.invalidateQueries({ queryKey: ['cards'] });
    },
  });

  const onDelete = useCallback(
    (index: number) => {
      const card = cards[index];

      Alert.alert(
        t('alert.title.card_remove'),
        t('alert.body.card_remove', { cardName: card.name }),
        [
          {
            text: t('alert.button.confirm'),
            onPress: () => {
              deleteMutation.mutate(index);
            },
          },
          { text: t('alert.button.cancel') },
        ],
      );
    },
    [t, cards, deleteMutation],
  );

  const onEdit = useCallback(
    (index: number) => {
      const card = cards[index];
      navigation.navigate('Edit', {
        index,
        card,
      });
    },
    [cards, navigation],
  );

  if (cards.length > 0) {
    return (
      <FlatList
        style={styles.cardList}
        data={cards}
        contentContainerStyle={[
          styles.cardListContainer,
          { paddingBottom: insets.bottom },
        ]}
        renderItem={card => (
          <CardView
            card={card.item}
            index={card.index}
            onPress={toggleHcef}
            onEdit={onEdit}
            onDelete={onDelete}
            mainText={
              card.item.sid === activeSid
                ? t('card.touch_to_deactivate')
                : t('card.touch_to_activate')
            }
          />
        )}
        ItemSeparatorComponent={ListSeparator}
        ListHeaderComponent={ListSeparator}
        ListFooterComponent={ListSeparator}
      />
    );
  } else {
    return (
      <View style={styles.placeholderContainer}>
        <PlaceholderText>{t('main.please_add_a_card')}</PlaceholderText>
      </View>
    );
  }
};

type MainScreenProps = NativeStackScreenProps<RootStackParams, 'Main'>;

const MainScreen = (props: MainScreenProps) => {
  const { navigation } = props;
  const insets = useSafeAreaInsets();

  const { t } = useTranslation();

  // check native hcef module
  useEffect(() => {
    if (!Hcef.support) {
      Alert.alert(t('alert.title.error'), t('alert.body.hcef_not_support'), [
        { text: t('alert.button.confirm') },
      ]);
      return;
    }

    if (!Hcef.enabled) {
      // Cards work as soon as NFC is turned on; no restart is needed.
      Alert.alert(t('alert.title.error'), t('alert.body.nfc_off'), [
        { text: t('alert.button.confirm') },
      ]);
    }
  }, [t]);

  // load card list from async storage
  const cardsQuery = useQuery({ queryKey: ['cards'], queryFn: getCards });

  const goToAdd = useCallback(() => {
    navigation.navigate('Add');
  }, [navigation]);

  return (
    <Container>
      {cardsQuery.isSuccess ? (
        <>
          <CardList cards={cardsQuery.data} />

          <Shadow
            containerStyle={[
              styles.addButtonContainer,
              { bottom: 24 + insets.bottom },
            ]}
            distance={4}
            offset={[0, 2]}
          >
            {/* shadow가 정상적으로 적용되지 않는 버그가 있어서 borderRadius 스타일을 분리 */}
            <AddButton onPress={goToAdd} style={styles.addButtonRadius}>
              <AddButtonIcon />
            </AddButton>
          </Shadow>
        </>
      ) : (
        <View>
          <ActivityIndicator size={'large'} />
        </View>
      )}
    </Container>
  );
};

const styles = StyleSheet.create({
  cardList: {
    alignSelf: 'stretch',
  },
  cardListContainer: {
    paddingHorizontal: 16,
  },
  placeholderContainer: {
    alignItems: 'center',
  },
  addButtonContainer: {
    position: 'absolute',
    right: 24,
    bottom: 24,
  },
  addButtonRadius: {
    borderRadius: 64,
  },
});

export default MainScreen;
