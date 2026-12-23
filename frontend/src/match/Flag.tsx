export function Flag({ team }: { team: string }) {
  return (
    <svg className="flag" aria-hidden="true" viewBox="0 0 60 40">
      {team === 'India' ? (
        <>
          <path fill="#ff9933" d="M0 0h60v40H0z" />
          <path fill="white" d="M0 13h60v14H0z" />
          <path fill="#138808" d="M0 27h60v13H0z" />
          <circle fill="none" stroke="#000080" cx="30" cy="20" r="5.6" />
          {Array.from({ length: 12 }, (_, i) => (
            <path key={i} d="M30 14.5v11" transform={'rotate(' + i * 15 + ' 30 20)'} stroke="#000080" strokeWidth=".4" />
          ))}
        </>
      ) : (
        <>
          <path fill="#092675" d="M0 0h60v40H0z" />
          <g stroke="white" strokeWidth="4">
            <path d="M0 0l28 18M0 18L28 0" />
            <path stroke="#df2336" strokeWidth="1.6" d="M0 0l28 18M0 18L28 0" />
            <path strokeWidth="7" d="M14 0v18M0 9h28" />
            <path stroke="#df2336" d="M14 0v18M0 9h28" />
          </g>
          <g fill="white">
            {[[14,29,1.7],[45,7,1],[37,18,1],[54,15,1],[49,23,0.6],[45,33,1]].map(([x,y,k]) => (
              <path key={y} transform={'translate(' + x + ' ' + y + ') scale(' + k + ')'}
                d="M0-4 1-1.5 3-2.5 2 0 4 1 1.5 1.5 2 4 0 2-2 4-1.5 1.5-4 1-2 0-3-2.5-1-1.5Z" />
            ))}
          </g>
        </>
      )}
    </svg>
  )
}
