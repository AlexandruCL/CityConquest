import { StyleSheet, Text, View } from 'react-native';

export function Notice({ text }: { text: string }) {
  return (
    <View style={styles.notice} accessibilityRole="alert">
      <Text style={styles.text}>{text}</Text>
    </View>
  );
}

const styles = StyleSheet.create({
  notice: { position: 'absolute', top: 0, left: 0, right: 0, paddingTop: 32, paddingBottom: 8, paddingHorizontal: 16, backgroundColor: '#B45309' },
  text: { color: '#fff', fontSize: 14, textAlign: 'center' },
});
