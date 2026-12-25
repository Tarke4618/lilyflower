import 'package:flutter/material.dart';
import 'app/theme.dart';

void main() {
  runApp(const LilyflowerApp());
}

class LilyflowerApp extends StatelessWidget {
  const LilyflowerApp({super.key});

  @override
  Widget build(BuildContext context) {
    return MaterialApp(
      title: 'Lilyflower Gallery',
      theme: RubyWhite(),
      darkTheme: CharcoalCrimson(),
      home: const GalleryHomePage(),
    );
  }
}

class GalleryHomePage extends StatelessWidget {
  const GalleryHomePage({super.key});

  @override
  Widget build(BuildContext context) {
    return Scaffold(
      appBar: AppBar(title: const Text('Lilyflower Gallery')),
      body: const Center(child: Text('Gallery Grid Coming Soon')),
      bottomNavigationBar: BottomNavigationBar(
        items: const [
          BottomNavigationBarItem(icon: Icon(Icons.photo), label: 'Photos'),
          BottomNavigationBarItem(icon: Icon(Icons.video_library), label: 'Videos'),
        ],
      ),
    );
  }
}
