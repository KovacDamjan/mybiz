const paths={
 overview:'M3 3h7v7H3z M14 3h7v7h-7z M3 14h7v7H3z M14 14h7v7h-7z',
 quote:'M5 4h14v16H5z M8 8h8 M8 12h8 M8 16h4',
 security:'M12 3 4 6v5c0 5 3 8 8 10 5-2 8-5 8-10V6z M9 12l2 2 4-4',
 calendar:'M4 5h16v15H4z M8 3v4 M16 3v4 M4 10h16 M8 14h2 M14 14h2 M8 17h2',
 tax:'M5 3h10l4 4v14H5z M14 3v5h5 M9 12h6 M9 16h6 M9 8h2',
 report:'M4 20h16 M6 16v-4h3v4z M11 16V9h3v7z M16 16V5h3v11z',
 asset:'m12 3 8 4.5v9L12 21l-8-4.5v-9L12 3Z M4 7.5l8 4.5 8-4.5 M12 12v9 M8 5.25l8 4.5v4',
 expense:'M5 3l2 2 2-2 2 2 2-2 2 2 2-2 2 2v16l-2-2-2 2-2-2-2 2-2-2-2 2-2-2z M8 9h8 M8 13h8 M8 17h4',
 finance:'M4 6h16v13H4z M4 8l13-4 3 2 M15 12h5v4h-5a2 2 0 0 1 0-4z',
 contract:'M5 4h14v16H5z M8 8h8 M8 12h8 M8 16h3',
 credit:'M6 3h9l4 4v14H6z M14 3v5h5 M9 13h7 M9 17h4',
 invoice:'M6 3h9l4 4v14H6z M14 3v5h5 M9 12h7 M9 16h7',
 people:'M16 21v-2a4 4 0 0 0-4-4H6a4 4 0 0 0-4 4v2 M9 11a4 4 0 1 0 0-8 4 4 0 0 0 0 8 M22 21v-2a4 4 0 0 0-3-4 M16 3a4 4 0 0 1 0 8',
 catalog:'m12 3 9 5-9 5-9-5 9-5Z M3 12l9 5 9-5 M3 16l9 5 9-5',
 plus:'M12 5v14 M5 12h14', arrow:'M5 12h14m-5-5 5 5-5 5', up:'m7 14 5-5 5 5', down:'m7 10 5 5 5-5',
 remove:'M4 7h16 M9 7V4h6v3m3 0-1 13H7L6 7 M10 10v6m4-6v6',
 download:'M12 3v12m-5-5 5 5 5-5 M5 16v4h14v-4', preview:'M2 12s4-6 10-6 10 6 10 6-4 6-10 6-10-6-10-6Z M12 14a2 2 0 1 0 0-4 2 2 0 0 0 0 4',
 exit:'M10 3H4v18h6 M9 12h12m-4-4 4 4-4 4', check:'m5 12 4 4L19 6',
 brief:'M4 7h16v13H4z M9 7V4h6v3 M4 12h16 M10 12v2h4v-2'
} as const;

export function Icon({name,size=18}:{name:keyof typeof paths;size?:number}){
 return <svg width={size} height={size} viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.7" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true"><path d={paths[name]}/></svg>;
}

export function Brand(){return <span className="brand"><svg aria-hidden="true" viewBox="0 0 32 32" width="36" height="36">
 <rect height="32" width="32" rx="9" fill="#cfe1ff"/><path fill="none" stroke="#19375f" strokeWidth="2.25" strokeLinecap="round" strokeLinejoin="round" d="M7.5 22V10l8.5 7.5 8.5-7.5v12M11.5 23.8h9"/>
 </svg><strong>MyBiz</strong></span>}
