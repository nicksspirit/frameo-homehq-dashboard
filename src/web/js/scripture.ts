export const verses = [
  { reference: 'John 3:16', text: 'For God so loved the world that he gave his one and only Son, that whoever believes in him shall not perish but have eternal life.' },
  { reference: '1 John 5:12–13', text: 'Whoever has the Son has life; whoever does not have the Son of God does not have life. I write these things to you who believe in the name of the Son of God so that you may know that you have eternal life.' },
  { reference: 'Revelation 3:20', text: 'Here I am! I stand at the door and knock. If anyone hears my voice and opens the door, I will come in and eat with that person, and they with me.' },
  { reference: '2 Corinthians 5:17', text: 'Therefore, if anyone is in Christ, the new creation has come: the old has gone, the new is here!' },
  { reference: 'James 2:26', text: 'As the body without the spirit is dead, so faith without deeds is dead.' },
  { reference: 'Ezekiel 36:27', text: 'And I will put my Spirit in you and move you to follow my decrees and be careful to keep my laws.' },
  { reference: 'Ephesians 4:32', text: 'Be kind and compassionate to one another, forgiving each other, just as in Christ God forgave you.' },
];

export function weeklyScripture(date: Date) {
  const day = Date.UTC(date.getFullYear(), date.getMonth(), date.getDate());
  const week = Math.floor((day + 3 * 86400000) / (7 * 86400000));
  const cycle = Math.floor(week / verses.length);
  const order = verses.map((_, index) => index);
  let seed = (cycle ^ 0x4a72c519) >>> 0;
  for (let i = order.length - 1; i > 0; i--) {
    seed = (Math.imul(seed, 1664525) + 1013904223) >>> 0;
    const j = seed % (i + 1);
    [order[i], order[j]] = [order[j], order[i]];
  }
  return verses[order[((week % verses.length) + verses.length) % verses.length]];
}

