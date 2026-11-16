import { Linking, Pressable, StyleSheet, Text, View } from 'react-native';

export function PermissionScreen() {
  return (
    <View style={styles.container}>
      <Text style={styles.text}>CityConquest needs your location to play</Text>
      <Pressable
        accessibilityRole="button"
        onPress={() => Linking.openSettings()}
        style={styles.button}
      >
        <Text style={styles.buttonText}>Open settings</Text>
      </Pressable>
    </View>
  );
}

const styles = StyleSheet.create({
  container: { flex: 1, alignItems: 'center', justifyContent: 'center', padding: 24, gap: 16 },
  text: { fontSize: 18, textAlign: 'center' },
  button: {
    minWidth: 44,
    minHeight: 44,
    paddingHorizontal: 20,
    justifyContent: 'center',
    alignItems: 'center',
    borderRadius: 8,
    backgroundColor: '#1d4ed8',
  },
  buttonText: { color: '#fff', fontSize: 16, fontWeight: '600' },
});
