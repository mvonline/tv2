export type VodLink = {
  url: string
  type: "mp4" | "hls" | "mkv" | "youtube" | "vimeo" | "embed" | string
  source: string
}

export type VodMovie = {
  title: string
  slug: string
  url: string
  poster: string | null
  genres: string[]
  description: string | null
  type: "movie"
  movie_link: string | null
  links: VodLink[]
}

export type VodEpisode = {
  season: string
  episode_number: string | null
  title: string
  url: string
  poster: string | null
  movie_link: string | null
  links: VodLink[]
}

export type VodSeries = {
  title: string
  slug: string
  url: string
  poster: string | null
  genres: string[]
  description: string | null
  type: "series"
  episode_count: number
  episodes: VodEpisode[]
}

export type VodCatalog = {
  source?: string
  scraped_at?: string
  stats?: {
    movies: number
    series: number
    episodes: number
  }
  movies: VodMovie[]
  series: VodSeries[]
}
