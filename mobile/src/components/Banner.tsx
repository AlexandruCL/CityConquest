import { StyleSheet, Text, View } from 'react-native';

export function Banner() {
  return (
    <View style={styles.banner} accessibilityRole="alert">
      <Text style={styles.text}>Disconnected. Reconnecting…</Text>
    </View>
  );
}

const styles = StyleSheet.create({
  banner: { position: 'absolute', top: 0, left: 0, right: 0, paddingTop: 32, paddingBottom: 8, paddingHorizontal: 16, backgroundColor: '#B91C1C' },
  text: { color: '#fff', fontSize: 14, textAlign: 'center' },
});
