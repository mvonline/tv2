// Each silhouette uses its tile's background as the cutout color.
const designs: Record<string, [string,string,string]> = {
  sport: ["#075346","#50efad","M50 4a46 46 0 1 0 .1 0M50 11v78M11 50h78M18 20Q61 50 18 80M82 20Q39 50 82 80"],
  movie: ["#543499","#c9a8ff","M5 22h90v62H5zM13 30h10v9H13zm0 18h10v9H13zm0 18h10v9H13zM77 30h10v9H77zm0 18h10v9H77zm0 18h10v9H77zM40 36v34l25-17z"],
  news: ["#123f85","#71ccff","M50 4a46 46 0 1 0 .1 0M50 5C20 22 20 78 50 95C80 78 80 22 50 5M6 50h88M13 26h74M13 74h74"],
  music: ["#822452","#ff91d1","M31 19L85 8v62a16 13 0 1 1-10-12V32l-34 7v40a16 13 0 1 1-10-12z"],
  kids: ["#844113","#ffbd58","M50 2L64 32L98 37L74 61L80 96L50 79L20 96L26 61L2 37L36 32Z M38 45v7M62 45v7M40 61Q50 72 60 61"],
  documentary: ["#184b39","#b7e970","M2 80L36 16L54 50L69 25L99 80Z M22 43L35 49L45 37M54 50L69 80M70 5a8 8 0 1 0 .1 0"],
  religious: ["#195169","#6fe3ed","M68 4A46 46 0 1 0 96 66A37 37 0 0 1 68 4M73 15L78 31L94 36L78 41L73 57L68 41L52 36L68 31Z"],
  entertainment: ["#8b303c","#ff9f91","M50 0L58 29L85 10L72 39L100 44L74 58L93 85L61 73L50 100L39 73L7 85L26 58L0 44L28 39L15 10L42 29Z M50 36a14 14 0 1 0 .1 0"],
  education: ["#304291","#a9baff","M6 18Q28 10 50 26Q72 10 94 18V82Q72 74 50 90Q28 74 6 82Z M50 26V90M16 35L39 41M16 48L39 54"],
  series: ["#6d3383","#ecabff","M8 34H92V88H8Z M22 22H78V34H22Z M32 10H68V22H32Z M41 46V76L65 61Z"],
  radio: ["#784028","#ffab75","M32 29a18 18 0 0 1 36 0v22a18 18 0 0 1-36 0zM13 42h10v9a27 27 0 0 0 54 0v-9h10v9a37 37 0 0 1-32 37v11H45V88a37 37 0 0 1-32-37z"],
  lifestyle: ["#713455","#ffbbce","M50 92C-44 32 26 -6 50 27C74 -6 144 32 50 92Z"],
  international: ["#16528a","#84d2ff","M3 42L39 39L45 4H55L61 39L97 42V53L61 59L57 83L70 90V97H30V90L43 83L39 59L3 53Z"],
  regional: ["#305740","#b9ed91","M50 98Q9 55 14 33A36 36 0 0 1 86 33Q91 55 50 98ZM50 19a16 16 0 1 0 .1 0"],
  national: ["#155561","#8de8eb","M4 20H96V80H4ZM16 31H84V69H16ZM25 85H75V93H25Z"],
  other: ["#394559","#a9bbd5","M8 8H44V44H8ZM56 8H92V44H56ZM8 56H44V92H8ZM74 56a18 18 0 1 0 .1 0"],
}

export function CategoryArt({ genre }: { genre: string }) {
  const [base, ink, path] = designs[genre] ?? designs.other
  const lines = genre === "news" || genre === "sport"
  return <svg className="category-art" aria-hidden="true" viewBox="0 0 100 100">
    {lines && <circle cx="50" cy="50" r="46" fill={ink}/>}
    <path d={path} fill={lines ? "none" : ink} fillRule="evenodd" stroke={base}
      strokeWidth={lines ? 4 : 3} strokeLinejoin="round" strokeLinecap="round"/>
  </svg>
}

export function tileColor(genre: string) {
  return (designs[genre] ?? designs.other)[0]
}

export function tileAccent(genre: string) {
  return (designs[genre] ?? designs.other)[1]
}
