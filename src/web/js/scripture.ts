export const verses = [
  { reference: 'John 3:16', text: 'For God so loved the world that he gave his one and only Son, that whoever believes in him shall not perish but have eternal life.' },
  { reference: '1 John 5:12–13', text: 'Whoever has the Son has life; whoever does not have the Son of God does not have life. I write these things to you who believe in the name of the Son of God so that you may know that you have eternal life.' },
  { reference: 'Revelation 3:20', text: 'Here I am! I stand at the door and knock. If anyone hears my voice and opens the door, I will come in and eat with that person, and they with me.' },
  { reference: '2 Corinthians 5:17', text: 'Therefore, if anyone is in Christ, the new creation has come: the old has gone, the new is here!' },
  { reference: 'James 2:26', text: 'As the body without the spirit is dead, so faith without deeds is dead.' },
  { reference: 'Ezekiel 36:27', text: 'And I will put my Spirit in you and move you to follow my decrees and be careful to keep my laws.' },
  { reference: 'Ephesians 4:32', text: 'Be kind and compassionate to one another, forgiving each other, just as in Christ God forgave you.' },
  { reference: "Philippians 1:6", text: "Being confident of this, that he who began a good work in you will carry it on to completion until the day of Christ Jesus." },
  { reference: "Acts 4:12", text: "Salvation is found in no one else, for there is no other name under heaven given to mankind by which we must be saved." },
  { reference: "Hebrews 13:8", text: "Jesus Christ is the same yesterday and today and forever." },
  { reference: "1 John 4:8", text: "Whoever does not love does not know God, because God is love." },
  { reference: "1 Peter 4:8", text: "Above all, love each other deeply, because love covers over a multitude of sins." },
  { reference: "Leviticus 19:18", text: "Do not seek revenge or bear a grudge against anyone among your people, but love your neighbor as yourself." },
  { reference: "1 John 3:16", text: "This is how we know what love is: Jesus Christ laid down his life for us. And we ought to lay down our lives for our brothers and sisters." },
  { reference: "Luke 6:35", text: "But love your enemies, do good to them, and lend to them without expecting to get anything back. Then your reward will be great, and you will be children of the Most High, because he is kind to the ungrateful and wicked." },
  { reference: "Matthew 7:12", text: "So in everything, do to others what you would have them do to you, for this sums up the Law and the Prophets." },
  { reference: "Psalm 119:18", text: "Open my eyes that I may see wonderful things in your law." },
  { reference: "2 Peter 1:21", text: "For prophecy never had its origin in the human will, but prophets, though human, spoke from God as they were carried along by the Holy Spirit." },
  { reference: "Jeremiah 33:3", text: "Call to me and I will answer you and tell you great and unsearchable things you do not know." },
  { reference: "Mark 11:24", text: "Therefore I tell you, whatever you ask for in prayer, believe that you have received it, and it will be yours." },
  { reference: "Isaiah 65:24", text: "Before they call I will answer; while they are still speaking I will hear." },
  { reference: "Jeremiah 29:13", text: "You will seek me and find me when you seek me with all your heart." },
  { reference: "Hebrews 4:16", text: "Let us then approach God’s throne of grace with confidence, so that we may receive mercy and find grace to help us in our time of need." },
];

export function weeklyScripture(date: Date) {
  const day = Date.UTC(date.getFullYear(), date.getMonth(), date.getDate());
  const week = Math.floor((day + 3 * 86400000) / (7 * 86400000));
  const cycle = Math.floor(week / verses.length);
  const order = shuffledOrder(cycle);
  const previous = shuffledOrder(cycle - 1);
  if (order[0] === previous[previous.length - 1]) [order[0], order[1]] = [order[1], order[0]];
  return verses[order[((week % verses.length) + verses.length) % verses.length]];
}

function shuffledOrder(cycle: number) {
  const order = verses.map((_, index) => index);
  let seed = (cycle ^ 0x4a72c519) >>> 0;
  for (let i = order.length - 1; i > 0; i--) {
    seed = (Math.imul(seed, 1664525) + 1013904223) >>> 0;
    const j = seed % (i + 1);
    [order[i], order[j]] = [order[j], order[i]];
  }
  return order;
}

