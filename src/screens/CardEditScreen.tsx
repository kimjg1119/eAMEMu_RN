import React, { useCallback, useMemo, useState } from 'react';
import {
  Alert,
  View,
  Text,
  ScrollView,
  StyleSheet,
  TextInputProps,
  ViewStyle,
  TextInputFocusEvent,
  TextInputBlurEvent,
  TouchableOpacityProps,
} from 'react-native';
import { NativeStackScreenProps } from '@react-navigation/native-stack';
import { useHeaderHeight } from '@react-navigation/elements';
import { Shadow } from 'react-native-shadow-2';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import styled from 'styled-components/native';
import Clipboard from '@react-native-clipboard/clipboard';
import { FontAwesome5 } from '@react-native-vector-icons/fontawesome5/static';
import { useSafeAreaInsets } from 'react-native-safe-area-context';

import CardConv from '../modules/CardConv';
import { RootStackParams } from '../../App';
import CardView from '../components/Card';
import { addCard, updateCard } from '../data/cards';
import { Card } from '../types';
import { useTranslation } from 'react-i18next';

type TextFieldProps = TextInputProps & {
  title: string;
  containerStyle?: ViewStyle;
};

const generateRandomCardNumber = () => {
  const getRandom4Byte = () => {
    return Math.trunc(Math.random() * 65536)
      .toString(16)
      .toUpperCase()
      .padStart(4, '0');
  };

  return `02FE${getRandom4Byte()}${getRandom4Byte()}${getRandom4Byte()}`;
};

const Container = styled.KeyboardAvoidingView`
  flex: 1;
  background-color: ${props => props.theme.colors.background};
`;

const FieldTitle = styled(Text)<{ $focused: boolean }>`
  font-size: 14px;
  font-weight: bold;
  color: ${props =>
    props.$focused
      ? props.theme.colors.primary
      : props.theme.colors.placeholder};
`;

const FieldBottomBorder = styled.View<{ $focused: boolean }>`
  padding-top: 2px;
  background-color: ${props =>
    props.$focused
      ? props.theme.colors.primary
      : props.theme.colors.placeholder};
  height: ${props => (props.$focused ? 2 : 1)}px;
`;

const StyledTextInput = styled.TextInput`
  font-size: 16px;
  padding-top: 4px;
  color: ${props =>
    props.editable !== false
      ? props.theme.colors.text
      : props.theme.colors.disabled};
`;

const ButtonContainer = styled.TouchableOpacity`
  height: 48px;
  background-color: ${props => props.theme.colors.primary};
  justify-content: center;
  align-items: center;
`;

const ButtonText = styled.Text`
  font-size: 16px;
  color: ${props => props.theme.colors.white};
`;

const OutlinedButtonContainer = styled.TouchableOpacity`
  height: 48px;
  margin-top: 12px;
  flex-direction: row;
  justify-content: center;
  align-items: center;
  border-width: 1px;
  border-color: ${props => props.theme.colors.primary};
  border-radius: 8px;
`;

const OutlinedButtonText = styled.Text`
  font-size: 16px;
  color: ${props => props.theme.colors.primary};
`;

const PasteIcon = styled(FontAwesome5).attrs({
  name: 'clipboard',
  iconStyle: 'regular',
})`
  color: ${props => props.theme.colors.primary};
  font-size: 16px;
  margin-right: 8px;
`;

type ButtonProps = {
  text: string;
  containerStyle: ViewStyle;
} & TouchableOpacityProps;

const Button = (props: ButtonProps) => {
  const { text, containerStyle, ...touchableProps } = props;

  return (
    <Shadow
      style={styles.buttonShadowStyle}
      containerStyle={containerStyle}
      distance={4}
    >
      {/* shadow가 정상적으로 적용되지 않는 버그가 있어서 borderRadius 스타일을 분리 */}
      <ButtonContainer {...touchableProps} style={styles.buttonBorderRadius}>
        <ButtonText>{text}</ButtonText>
      </ButtonContainer>
    </Shadow>
  );
};

const TextField = (props: TextFieldProps) => {
  const { onFocus, onBlur, title, containerStyle, ...textInputProps } = props;

  const [isFocused, setIsFocused] = useState<boolean>(false);
  const onFocusCallback = useCallback(
    (event: TextInputFocusEvent) => {
      setIsFocused(true);
      onFocus?.(event);
    },
    [onFocus],
  );

  const onBlurCallback = useCallback(
    (event: TextInputBlurEvent) => {
      setIsFocused(false);
      onBlur?.(event);
    },
    [onBlur],
  );

  return (
    <View style={containerStyle}>
      <FieldTitle $focused={isFocused}>{title}</FieldTitle>
      <StyledTextInput
        onFocus={onFocusCallback}
        onBlur={onBlurCallback}
        {...textInputProps}
      />
      <FieldBottomBorder $focused={isFocused} />
    </View>
  );
};

type CardAddScreenProps = NativeStackScreenProps<RootStackParams, 'Add'>;
type CardEditScreenProps = NativeStackScreenProps<RootStackParams, 'Edit'>;

const CardEditScreen = (props: CardAddScreenProps | CardEditScreenProps) => {
  const { t } = useTranslation();
  const insets = useSafeAreaInsets();
  const headerHeight = useHeaderHeight();
  const initialData = props.route.params?.card ?? undefined;

  const [mode] = useState<'add' | 'edit'>(() => {
    return initialData ? 'edit' : 'add';
  });

  const [cardName, setCardName] = useState<string>(initialData?.name ?? 'eAM');
  const [cardNumber, setCardNumber] = useState<string>(() => {
    return initialData?.sid ?? generateRandomCardNumber();
  });
  const uid = useQuery({
    queryKey: ['uid', cardNumber],
    queryFn: () => CardConv.convertSID(cardNumber),
  });

  const styledUid = useMemo(() => {
    if (!uid.isSuccess) {
      return t('card_edit.loading_card_number');
    }

    return (
      uid.data.match(/[A-Za-z0-9]{4}/g)?.join(' - ') ??
      t('card_edit.invalid_card_number')
    );
  }, [t, uid]);

  const onChangeCardName = useCallback((s: string) => {
    setCardName(s);
  }, []);

  const changeCardNumber = useCallback(() => {
    setCardNumber(generateRandomCardNumber());
  }, []);

  // Lets a card from the original eAMEMu app be brought over by copying its number there.
  const pasteCardNumber = useCallback(async () => {
    try {
      const text = await Clipboard.getString();
      setCardNumber(await CardConv.convertKonamiID(text));
    } catch {
      Alert.alert(
        t('alert.title.error'),
        t('alert.body.invalid_clipboard_card_number'),
        [{ text: t('alert.button.confirm') }],
      );
    }
  }, [t]);

  const queryClient = useQueryClient();
  const addMutation = useMutation({
    mutationFn: (card: Card) => {
      return addCard(card);
    },
    onSuccess: async () => {
      await queryClient.invalidateQueries({ queryKey: ['cards'] });
      props.navigation.goBack();
    },
  });
  const editMutation = useMutation({
    mutationFn: ({ index, card }: { index: number; card: Card }) => {
      return updateCard(index, card);
    },
    onSuccess: async () => {
      await queryClient.invalidateQueries({ queryKey: ['cards'] });
      props.navigation.goBack();
    },
  });

  const save = useCallback(() => {
    const card = {
      sid: cardNumber,
      name: cardName,
    };

    if (mode === 'add') {
      addMutation.mutate(card);
    } else {
      editMutation.mutate({ index: props.route.params!.index, card: card });
    }
  }, [
    addMutation,
    cardName,
    cardNumber,
    editMutation,
    mode,
    props.route.params,
  ]);

  return (
    // Edge-to-edge stops adjustResize from shrinking the window, so the view has to make room
    // for the keyboard itself. The offset accounts for the header above this screen.
    <Container behavior="padding" keyboardVerticalOffset={headerHeight}>
      <ScrollView
        contentContainerStyle={[
          styles.scrollView,
          { paddingBottom: 16 + insets.bottom },
        ]}
        keyboardShouldPersistTaps="handled"
      >
        <CardView
          card={{
            sid: cardNumber,
            name: cardName,
          }}
          mainText={t('card_edit.card_preview')}
          index={0 /* dummy index */}
          disabledMainButton={true}
          hideBottomMenu={true}
        />

        <View style={[styles.fieldItemContainer]}>
          <TextField
            title={t('card_edit.card_name')}
            value={cardName}
            onChangeText={onChangeCardName}
          />
        </View>

        <View style={styles.fieldItemContainer}>
          <TextField
            title={t('card_edit.card_number')}
            value={styledUid}
            editable={false}
          />
          <Button
            containerStyle={styles.cardNumberChangeButton}
            onPress={changeCardNumber}
            disabled={!uid.isSuccess}
            text={t('card_edit.change_card_number')}
          />
          <OutlinedButtonContainer onPress={pasteCardNumber}>
            <PasteIcon />
            <OutlinedButtonText>
              {t('card_edit.paste_card_number')}
            </OutlinedButtonText>
          </OutlinedButtonContainer>
        </View>

        <Button
          onPress={save}
          containerStyle={styles.saveButton}
          text={t('card_edit.save')}
        />
      </ScrollView>
    </Container>
  );
};

const styles = StyleSheet.create({
  screen: {
    flex: 1,
  },
  scrollView: {
    padding: 16,
  },
  fieldItemContainer: {
    paddingTop: 32,
  },
  buttonShadowStyle: {
    width: '100%',
  },
  buttonBorderRadius: {
    borderRadius: 8,
  },
  saveButton: {
    marginTop: 32,
  },
  cardNumberChangeButton: {
    marginTop: 16,
  },
});

export default CardEditScreen;
