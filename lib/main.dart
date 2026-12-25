import 'package:flutter/material.dart';

void main() {
  runApp(const LilyflowerApp());
}

// Core colors: Crimson Red (#D32F2F) on White/Charcoal
const Color redPrimary = Color(0xFFD32F2F);
const Color redDark = Color(0xFFB71C1C);

class LilyflowerApp extends StatelessWidget {
  const LilyflowerApp({super.key});

  @override
  Widget build(BuildContext context) {
    return MaterialApp(
      title: 'Lilyflower Gallery',
      theme: ThemeData(
        colorScheme: ColorScheme.light(primary: redPrimary, secondary: redDark),
        scaffoldBackgroundColor: const Color(0xFFF8F9FA),
        useMaterial3: true,
      ),
      darkTheme: ThemeData(
        colorScheme: ColorScheme.dark(primary: redPrimary, secondary: redDark),
        scaffoldBackgroundColor: const Color(0xFF121212),
        useMaterial3: true,
      ),
      home: const MainScreen(),
    );
  }
}

class MainScreen extends StatefulWidget {
  const MainScreen({super.key});
  @override
  State<MainScreen> createState() => _MainScreenState();
}

class _MainScreenState extends State<MainScreen> {
  int _selectedIndex = 0;

  static const List<Widget> _pages = [
    Center(child: Text('Photos Grid', style: TextStyle(fontSize: 24))),
    Center(child: Text('Videos Grid', style: TextStyle(fontSize: 24))),
  ];

  void _onTap(int index) => setState(() => _selectedIndex = index);

  @override
  Widget build(BuildContext context) {
    return Scaffold(
      appBar: AppBar(title: const Text('Lilyflower Gallery')),
      body: _pages[_selectedIndex],
      bottomNavigationBar: NavigationBar(
        selectedIndex: _selectedIndex,
        onDestinationSelected: _onTap,
        destinations: const [
          NavigationDestination(icon: Icon(Icons.photo), label: 'Photos'),
          NavigationDestination(icon: Icon(Icons.video_library), label: 'Videos'),
        ],
      ),
    );
  }
}
